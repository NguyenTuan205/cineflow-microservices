# CineFlow Microservices — System Architecture & Design

> **Project Goal:** An event-driven cinema ticket booking platform built with **Java 21** and **Spring Boot**, focused on three practical backend challenges: **handling concurrent seat bookings**, **managing 10-minute seat holds**, and **keeping payments and events idempotent**.

---

## 1. System Architecture

CineFlow is organized as a Maven multi-module repository with **1 API Gateway**, **5 Core Microservices**, **1 Shared Event Module**, and **1 End-to-End Test Suite**. Each stateful service has its own separate PostgreSQL database (*Database per Service*).

```mermaid
flowchart LR
    Client["Client (Web / API Consumer)"] --> GW["API Gateway\n(Spring Cloud Gateway)\nJWT Check & Routing"]

    GW --> Auth["Auth Service\n(User & JWT)"]
    GW --> Showtime["Showtime Service\n(Movies, Rooms, Showtimes, Showtime Seats)"]
    GW --> Booking["Booking Service\n(Seat Hold & Bookings)"]
    GW --> Payment["Payment Service\n(Mock Payments & Idempotency)"]

    Booking -->|"Internal REST\nSeat Hold (Optimistic Lock)"| Showtime

    Showtime -.-> Redis[("Redis\nCatalog Cache")]
    Booking -.-> RedisLock[("Redis\nShort-Lived Distributed Lock")]

    Booking <-->|"Kafka Events"| Kafka[["Apache Kafka (KRaft)"]]
    Payment <-->|"Kafka Events"| Kafka
    Kafka -->|"Confirmed / Cancelled / Expired"| Showtime
    Kafka -->|"Confirmed / Cancelled / Refunded"| Noti["Notification Service\n(Ticket & Notice Emitter)"]

    Auth --> DB_Auth[("PostgreSQL\nauth_db")]
    Showtime --> DB_Show[("PostgreSQL\nshowtime_db")]
    Booking --> DB_Book[("PostgreSQL\nbooking_db")]
    Payment --> DB_Pay[("PostgreSQL\npayment_db")]
```

### Component Responsibilities

| Component | Main Responsibility | Key Tools & Patterns |
| :--- | :--- | :--- |
| **API Gateway** | Single entry point: routes requests to services and checks JWT tokens and `Role` permissions. | Spring Cloud Gateway, Reactive WebFlux |
| **Auth Service** | `User` registration, login, `Role` management (`CUSTOMER`, `ADMIN`), and JWT creation. | Spring Security, JWT, Flyway, PostgreSQL |
| **Showtime Service** | Manages movies, theaters, screen rooms, `Showtime` schedules (50 `Showtime Seat`s per `Showtime`), `Seat Hold` requests, and seat updates from Kafka. | Optimistic Locking, Kafka Consumer, Flyway |
| **Booking Service** | Manages `Booking` status (`PENDING` → `CONFIRMED` / `CANCELLED` / `EXPIRED`), short-lived Redis locks, 10-minute `Seat Hold` expiry, and anti-hoarding cooldowns. | Redisson MultiLock, OpenFeign, Kafka |
| **Payment Service** | Handles mock `Payment` requests (`SUCCESS` / `FAILED`) and prevents double charges with `Idempotency-Key`. | Idempotency Key (DB unique constraint), Kafka |
| **Notification Service** | Stateless Kafka consumer that creates simulated ticket notices when a `Booking` is confirmed. | Stateless Kafka Consumer, In-Memory Store |
| **Common Events** | Shared immutable event records and Kafka topic names. Contains no entities or business logic. | Java Records |
| **Frontend** | Consumer cinema UI (editorial Landing Page with 3D hero & Spotlight, live `Seat` map, checkout countdown, QR tickets, Dark/Light mode) and `ADMIN` console. | React 19, TypeScript, Vite, Tailwind CSS v4, Three.js, Nginx |

---

## 2. Core Technical Challenges & Design Decisions

### Challenge 1: Concurrent Seat Booking & Deadlock Prevention
* **Problem:** Many `User`s click "Book" on the same `Showtime Seat` at the same time, or two `User`s try to book overlapping `Seat`s in opposite order (`[A1, A2]` vs `[A2, A1]`), which can cause double-booking or lock deadlocks.
* **Solution:**
  1. **Short-Lived Redis MultiLock:** Before locking, `Booking Service` sorts the requested `Seat` IDs from lowest to highest so every request locks seats in the same order. This prevents deadlocks. It takes a short-lived multi-lock in Redis (TTL ~5 seconds) only while holding the seats, and always releases it in a `finally` block. Other requests that cannot get the lock fail fast with `409 Conflict`.
  2. **Fail-Open Fallback:** If Redis is down or cannot be reached, `Booking Service` logs a warning and continues calling `Showtime Service` instead of blocking all bookings.
  3. **Database Optimistic Locking:** `Showtime Service` changes `Showtime Seat`s from `AVAILABLE` to `LOCKED` (saving the 10-minute `Seat Hold` time) using version-based optimistic locking and a unique rule on `(Showtime, Seat)`. Even if Redis is down, two `Booking`s can never hold the same `Showtime Seat`.
  4. **Lazy Expiry Check:** If `Showtime Service` saves a `Seat Hold` but `Booking Service` fails to save the `Booking`, no extra rollback API is needed. Any `LOCKED` `Showtime Seat` whose hold time has passed is shown as `AVAILABLE` and can be booked by new requests.

### Challenge 2: 10-Minute Seat Hold & Anti-Hoarding
* **Problem:** A `CUSTOMER` `User` creates a `Booking` and leaves the checkout page without paying, or keeps holding and dropping `Seat`s to block others.
* **Solution:**
  * The 10-minute `Seat Hold` is saved in the database (`PENDING` `Booking` with an expiry time; `LOCKED` `Showtime Seat` with a hold expiry time) instead of keeping a Redis lock open for 10 minutes.
  * A scheduled job in `Booking Service` checks for expired `PENDING` `Booking`s in small batches, updates them to `EXPIRED`, and saves an expiration event in the same database transaction.
  * `Showtime Service` reads that event from Kafka and sets the `Showtime Seat`s back to `AVAILABLE` only if they still belong to that `Booking`.
  * **Anti-Hoarding Cooldown:** If a `User` lets too many `Booking`s expire for the same `Showtime`, a short cooldown stops them from holding more seats.

### Challenge 3: Payment & Event Idempotency
* **Problem:** Slow networks can cause clients to send the same `POST /api/v1/payments` request twice, or Kafka can deliver the same message more than once.
* **Solution:**
  * Clients send an `Idempotency-Key` header on `POST /api/v1/payments`. `Payment Service` checks this key with a unique database constraint: a safe retry returns the saved `Payment` result without charging twice, while a different request body using the same key is rejected.
  * Kafka consumers check the current `Booking`, `Showtime Seat`, or `Payment` status and skip already-processed events so duplicate messages do not break state.

---

## 3. Database Architecture (Database per Service)

Each stateful service has its own separate PostgreSQL database (`auth_db`, `showtime_db`, `booking_db`, `payment_db`) managed with Flyway migrations. Cross-database joins and foreign keys between services are not allowed.

```mermaid
erDiagram
    %% auth_db
    USERS {
        bigint id PK
        string email UK
        string password_hash
        string full_name
        string role "CUSTOMER | ADMIN"
        datetime created_at
    }

    %% showtime_db
    MOVIES ||--o{ SHOWTIMES : "has"
    THEATERS ||--o{ SCREEN_ROOMS : "contains"
    SCREEN_ROOMS ||--o{ SEATS : "defines"
    SCREEN_ROOMS ||--o{ SHOWTIMES : "hosts"
    SHOWTIMES ||--o{ SHOWTIME_SEATS : "generates"
    SEATS ||--o{ SHOWTIME_SEATS : "maps to"

    MOVIES {
        bigint id PK
        string title
        int duration_minutes
        string genre
        date release_date
        string poster_url "Nullable (2:3 poster)"
        string backdrop_url "Nullable (16:9 backdrop)"
    }

    SHOWTIMES {
        bigint id PK
        bigint movie_id FK
        bigint room_id FK
        datetime start_time
        decimal base_price
    }

    SHOWTIME_SEATS {
        bigint id PK
        bigint showtime_id FK "UK(showtime, seat)"
        bigint seat_id FK
        string seat_code
        string status "AVAILABLE | LOCKED | BOOKED"
        uuid hold_booking_id
        bigint hold_user_id
        datetime hold_expires_at
        int version "Optimistic Lock"
    }

    %% booking_db
    BOOKINGS ||--|{ BOOKING_ITEMS : "contains"

    BOOKINGS {
        uuid id PK
        bigint user_id
        bigint showtime_id
        decimal total_amount
        string status "PENDING | CONFIRMED | CANCELLED | EXPIRED"
        datetime expires_at
        datetime created_at
    }

    BOOKING_ITEMS {
        bigint id PK
        uuid booking_id FK
        bigint showtime_seat_id
        string seat_code
        decimal price
    }

    BOOKING_OUTBOX_EVENTS {
        uuid id PK
        string aggregate_type
        string aggregate_id
        string event_type "CONFIRMED | CANCELLED | EXPIRED | REFUND_REQUESTED"
        jsonb payload
        string status "NEW | SENT"
        datetime created_at
    }

    %% payment_db
    PAYMENTS {
        uuid id PK
        uuid booking_id
        bigint user_id
        string idempotency_key UK
        decimal amount
        string status "SUCCESS | FAILED | REFUNDED"
        string failure_reason
        datetime created_at
    }

    PAYMENT_OUTBOX_EVENTS {
        uuid id PK
        string aggregate_type
        string aggregate_id
        string event_type "SUCCEEDED | FAILED | REFUNDED"
        jsonb payload
        string status "NEW | SENT"
        datetime created_at
    }
```

---

## 4. End-to-End Booking & Payment Flow

```mermaid
sequenceDiagram
    actor U as Customer
    participant GW as API Gateway
    participant R as Redis
    participant B as Booking Service
    participant S as Showtime Service
    participant P as Payment Service
    participant K as Kafka
    participant N as Notification Service

    Note over U,S: Phase 1: Seat Selection & 10-Minute Seat Hold
    U->>GW: POST /api/v1/bookings
    GW->>GW: Check JWT & Forward User Info
    GW->>B: Forward Request
    B->>B: Sort Seat IDs (Prevent Deadlock)
    B->>R: Acquire Short-Lived MultiLock (5s TTL)
    alt Lock Already Taken
        R-->>B: Lock Failed
        B-->>U: 409 Conflict
    else Lock Acquired (or Fail-Open if Redis Down)
        B->>S: Internal Seat Hold (Optimistic Lock)
        S-->>B: 200 OK (Seat Prices & Hold Expiry)
        B->>B: Save Booking (PENDING, +10m)
        B->>R: Release MultiLock (finally)
        B-->>U: 201 Created
    end

    Note over U,P: Phase 2: Idempotent Payment
    U->>GW: POST /api/v1/payments (Idempotency-Key)
    GW->>P: Forward Request
    P->>P: Check Idempotency-Key & Save Payment (Local TX)
    P-->>U: 201 Created / 200 OK (Safe Retry)

    Note over B,N: Phase 3: Async Updates via Kafka
    alt Payment Succeeded
        P->>K: Publish payment.succeeded
        K->>B: Consume payment.succeeded
        alt Booking is PENDING and Not Expired
            B->>B: Update Booking -> CONFIRMED
            B->>K: Publish booking.confirmed
            K->>S: Update Showtime Seats -> BOOKED
            K->>N: Send Ticket Notice
        else Late Payment (Booking EXPIRED or CANCELLED)
            B->>B: Keep EXPIRED/CANCELLED & Request Refund
            B->>K: Publish payment.refund_requested
            K->>P: Update Payment -> REFUNDED
        end
    else Payment Failed
        P->>K: Publish payment.failed
        K->>B: Consume payment.failed
        B->>B: Keep Booking PENDING (Can Retry Until Expiry or Cancel)
    end
```

---

## 5. Tech Stack

* **Language & Framework:** Java 21, Spring Boot 3.4, Spring Cloud 2024 (Gateway, OpenFeign)
* **Databases & Migrations:** PostgreSQL 16 (4 separate databases), Flyway
* **Caching & Distributed Locking:** Redis 7, Redisson, Spring Data Redis
* **Messaging:** Apache Kafka (KRaft mode), Spring Kafka
* **Security:** Spring Security, HS256 JWT
* **Testing:** JUnit 5, Awaitility, Testcontainers (PostgreSQL, Redis, Kafka), Cross-Service E2E Suite
* **Frontend:** React 19, TypeScript, Vite, Tailwind CSS v4, Three.js (procedural 3D hero), Vitest, Nginx
* **Containers & Docs:** Docker multi-stage builds, Docker Compose (`develop.watch` + `docker-compose.dev.yml` HMR), OpenAPI / Swagger 3
