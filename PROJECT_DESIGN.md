# CineFlow Microservices — System Architecture & Design

> **Project Goal:** An event-driven cinema ticket booking platform built with Java 21 and Spring Boot, engineered to solve core distributed-systems challenges: **high-concurrency seat contention**, **distributed transactions via Choreography Saga and Transactional Outbox**, **late-payment compensation**, **end-to-end idempotency**, and **gateway-terminated security**.

---

## 1. System Architecture

CineFlow is structured as a Maven multi-module monorepo consisting of **1 API Gateway**, **5 Core Microservices**, **1 Shared Event Contract Module**, and **1 End-to-End Test Suite**. Each stateful service owns a dedicated PostgreSQL database (*Database per Service*).

```mermaid
flowchart LR
    Client["Client (Web / API Consumer)"] --> GW["API Gateway\n(Spring Cloud Gateway)\nJWT Verification & Routing"]

    GW --> Auth["Auth Service\n(User & JWT Issuance)"]
    GW --> Showtime["Showtime Service\n(Movies, Rooms, Showtimes, Showtime Seats)"]
    GW --> Booking["Booking Service\n(Seat Hold, Bookings, Saga Orchestration)"]
    GW --> Payment["Payment Service\n(Mock Payments, Idempotency & Refunds)"]

    Booking -->|"Sync Internal REST\nSeat Hold (Optimistic Lock)"| Showtime

    Showtime -.-> Redis[("Redis\nStatic Catalog Cache")]
    Booking -.-> RedisLock[("Redis\nShort-Lived Distributed Lock")]

    Booking <-->|"Kafka Events\n(Transactional Outbox)"| Kafka[["Apache Kafka (KRaft)"]]
    Payment <-->|"Kafka Events\n(Transactional Outbox)"| Kafka
    Kafka -->|"Confirmed / Cancelled / Expired"| Showtime
    Kafka -->|"Confirmed / Cancelled / Refunded"| Noti["Notification Service\n(Stateless Ticket & Notice Emitter)"]

    Auth --> DB_Auth[("PostgreSQL\nauth_db")]
    Showtime --> DB_Show[("PostgreSQL\nshowtime_db")]
    Booking --> DB_Book[("PostgreSQL\nbooking_db")]
    Payment --> DB_Pay[("PostgreSQL\npayment_db")]
```

### Component Responsibilities

| Component | Primary Responsibility | Key Patterns & Technologies |
| :--- | :--- | :--- |
| **API Gateway** | Single public entry point: routes traffic, enforces HS256 JWT verification, enforces Role-based access (`ADMIN` vs `CUSTOMER`), strips spoofed identity headers, and blocks external access to internal endpoints. | Spring Cloud Gateway, Reactive WebFlux |
| **Auth Service** | `User` registration, login, `Role` assignment (`CUSTOMER`, `ADMIN`), admin seeding, and JWT issuance. | Spring Security, JWT, Flyway, PostgreSQL |
| **Showtime Service** | Manages movies, theaters, screen rooms, `Showtime` schedules (auto-generating 50 `Showtime Seat`s per `Showtime`), internal `Seat Hold` acquisition, and asynchronous seat confirmation/release via Kafka. | Optimistic Locking, Redis Cache (static catalog only), Kafka Consumer, Flyway |
| **Booking Service** | Manages `Booking` lifecycle (`PENDING` $\rightarrow$ `CONFIRMED` / `CANCELLED` / `EXPIRED`), short-lived distributed locking, 10-minute `Seat Hold` expiration, anti-hoarding cooldowns, Outbox relay, and `Late Payment` detection. | Redisson MultiLock, OpenFeign + Resilience4j, Transactional Outbox, Kafka |
| **Payment Service** | Processes `Payment` requests (`SUCCESS` / `FAILED`), guarantees idempotency via `Idempotency-Key`, publishes payment outcomes through Outbox, and handles `REFUNDED` compensation on `Late Payment`. | Idempotency Key (DB unique constraint), Transactional Outbox, Kafka |
| **Notification Service** | Stateless Kafka consumer that issues simulated QR ticket notifications on `Booking` confirmation, plus cancellation and refund notices. | Stateless Kafka Consumer, In-Memory Store |
| **Common Events** | Shared immutable event contracts, topic names, and dead-letter topic naming utilities. Contains zero entities or business logic. | Java Records |

---

## 2. Core Technical Challenges & Design Decisions

### Challenge 1: Concurrent Seat Contention & Deadlock Prevention
* **Scenario:** Multiple `User`s simultaneously click "Book" on the same `Showtime Seat`, or two `User`s request overlapping `Seat` sets in opposite order (`[A1, A2]` vs `[A2, A1]`), risking double-booking or lock deadlocks.
* **Defense-in-Depth Solution:**
  1. **Short-Lived Distributed MultiLock (In-Memory Guard):** Before acquiring locks, `Booking Service` sorts the requested `Seat` identifiers in ascending order to establish a canonical lock acquisition order and eliminate circular deadlocks. It acquires a short-lived multi-lock on Redis (TTL ~5 seconds) solely for the duration of the hold handshake, releasing it immediately in a `finally` block. Contending requests that fail to acquire the lock are rejected immediately with `409 Conflict`.
  2. **Fail-Open Resilience:** If Redis is temporarily unreachable, `Booking Service` logs a warning and fails open to `Showtime Service` rather than turning Redis into a hard single point of failure for bookings.
  3. **Database Optimistic Locking (Final Authority):** `Showtime Service` transitions `Showtime Seat`s from `AVAILABLE` to `LOCKED` (recording the 10-minute `Seat Hold` window) using versioned optimistic locking combined with a uniqueness constraint per `(Showtime, Seat)`. Even during a Redis outage, two `Booking`s can never hold the same `Showtime Seat`.
  4. **Lazy Expiry Takeover:** If a `Seat Hold` is committed in `Showtime Service` but `Booking` persistence fails (or times out), `Showtime Service` requires no synchronous rollback endpoint. Any `LOCKED` `Showtime Seat` whose hold timestamp has elapsed is treated as `AVAILABLE` on read and reclaimable by subsequent `Seat Hold` requests.

### Challenge 2: 10-Minute Seat Hold & Anti-Hoarding
* **Scenario:** A `CUSTOMER` `User` creates a `Booking` and abandons checkout without paying, or repeatedly holds and abandons `Seat`s to block inventory.
* **Solution (Business Lease Instead of Long-Lived Locks):**
  * The 10-minute `Seat Hold` is modeled as persisted business state (`PENDING` `Booking` with an expiration timestamp; `LOCKED` `Showtime Seat` with a hold expiration timestamp) rather than holding a Redis distributed lock for 10 minutes.
  * A scheduled expiration job in `Booking Service` polls overdue `PENDING` `Booking`s in batches using row-level skip-locked reads, transitions them to `EXPIRED`, and records an expiration event in the Outbox within the same local transaction.
  * `Showtime Service` consumes the expiration event and releases the `Showtime Seat`s back to `AVAILABLE` only if they are still held by that `Booking`.
  * **Anti-Hoarding Cooldown:** Repeatedly letting `Booking`s expire for the same `Showtime` triggers a temporary cooldown preventing seat hoarding.

### Challenge 3: Distributed Transactions, Two-Way Outbox & Late Payment Compensation
* **Scenario:** `Showtime Service`, `Booking Service`, and `Payment Service` own separate PostgreSQL databases, making distributed ACID transactions impossible. Furthermore, a **Late Payment** can occur when a `SUCCESS` `Payment` arrives right after the 10-minute `Seat Hold` expires and the `Booking` is marked `EXPIRED`.
* **Solution (Choreography Saga + Transactional Outbox + Blocking Retry/DLT):**
  * **Two-Way Transactional Outbox:** Both `Booking Service` and `Payment Service` persist business state changes and Outbox event records within the **same local database transaction**. Background relay schedulers publish pending Outbox records to Kafka, eliminating dual-write inconsistencies.
  * **Decoupled Payment Execution:** `Payment Service` processes `POST /payments` independently without a synchronous lookup to `Booking Service`, persisting the `Payment` and its Outbox event locally. Authoritative lifecycle validation happens asynchronously in `Booking Service`.
  * **Retry-Friendly Payment Failure:** When a `Payment` fails (`FAILED`), `Booking Service` intentionally keeps the `Booking` in `PENDING` status so the `CUSTOMER` can retry payment within the remaining 10-minute `Seat Hold` window. Seats are released only on explicit cancellation (`CANCELLED`) or timeout (`EXPIRED`).
  * **Asynchronous Seat Finalization:** `Showtime Service` consumes `Booking` confirmation, cancellation, and expiration events asynchronously to mark seats `BOOKED` or release them to `AVAILABLE`.
  * **Late Payment Compensation:** If `Booking Service` receives a `Payment` success event for a `Booking` already in `EXPIRED` or `CANCELLED` status, it refuses to confirm the `Booking` and instead records a refund-request Outbox event. `Payment Service` consumes that event and transitions the `Payment` to `REFUNDED`.
  * **Safe Ticket Issuance:** `Notification Service` issues ticket QR codes only upon consuming `Booking` confirmation events—never directly from `Payment` success events.
  * **Blocking Retry & Per-Service DLT:** All four Kafka consumer services use blocking exponential-backoff retries (`1s` $\rightarrow$ `2s` $\rightarrow$ `4s`) to preserve per-`Booking` message ordering, routing exhausted or malformed payloads to per-service Dead Letter Topics (`<topic>.<service>.dlt`).

### Challenge 4: Payment & Consumer Idempotency
* **Scenario:** Network timeouts cause clients to retry `POST /payments`, or Kafka at-least-once delivery redelivers an event.
* **Solution:**
  * Clients supply an `Idempotency-Key` header on `POST /payments`. `Payment Service` enforces uniqueness at the database level and returns the existing `Payment` outcome on safe retries (rejecting mismatched payloads reusing the same key).
  * All Kafka consumers enforce idempotent state transitions (checking current `Booking`, `Showtime Seat`, or `Payment` state and deduplicating processed events).

### Challenge 5: Gateway-Terminated Security & Caching Strategy
* **Gateway-Terminated JWT Authentication:** `API Gateway` is the sole public entry point. It validates HS256 JWT tokens, enforces `ADMIN` `Role` requirements on catalog mutations, strips any client-supplied identity headers, forwards verified identity headers downstream, and blocks all external calls to internal routes (`/internal/**`).
* **Selective Caching:** Only static or slow-changing catalog data (movies, theaters, `Showtime` metadata) is cached in Redis. Live `Showtime Seat` availability is never cached with long TTLs so customers always see real-time inventory.

---

## 3. Database Architecture (Database per Service)

Each stateful service has its own isolated PostgreSQL database (`auth_db`, `showtime_db`, `booking_db`, `payment_db`) managed via Flyway migrations. Cross-database joins and foreign keys across service boundaries are strictly prohibited.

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

## 4. End-to-End Saga Flow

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
    GW->>GW: Verify JWT & Inject Identity Headers
    GW->>B: Forward Request
    B->>B: Sort Seat IDs (Deadlock Prevention)
    B->>R: Acquire Short-Lived MultiLock (5s TTL)
    alt Lock Contention
        R-->>B: Lock Unavailable
        B-->>U: 409 Conflict
    else Lock Acquired (or Fail-Open if Redis Down)
        B->>S: Internal Seat Hold (Optimistic Lock)
        S-->>B: 200 OK (Held Prices & Hold Expiry)
        B->>B: Persist Booking (PENDING, +10m)
        B->>R: Release MultiLock (finally)
        B-->>U: 201 Created
    end

    Note over U,P: Phase 2: Idempotent Payment Attempt
    U->>GW: POST /api/v1/payments (Idempotency-Key)
    GW->>P: Forward Request
    P->>P: Check Idempotency-Key & Persist Payment + Outbox (Local TX)
    P-->>U: 201 Created / 200 OK (Idempotent Replay)

    Note over B,N: Phase 3: Asynchronous Choreography Saga
    alt Payment Succeeded
        P->>K: Publish payment.succeeded
        K->>B: Consume payment.succeeded
        alt Booking is PENDING and Not Expired
            B->>B: Update Booking -> CONFIRMED + Outbox (Local TX)
            B->>K: Publish booking.confirmed
            K->>S: Confirm Showtime Seats -> BOOKED
            K->>N: Issue Ticket Notification
        else Late Payment (Booking is EXPIRED or CANCELLED)
            B->>B: Keep EXPIRED/CANCELLED + Outbox Refund Request
            B->>K: Publish payment.refund_requested
            K->>P: Transition Payment -> REFUNDED
        end
    else Payment Failed
        P->>K: Publish payment.failed
        K->>B: Consume payment.failed
        B->>B: Keep Booking PENDING (Retry Allowed Until Expiry or Cancel)
    end
```

---

## 5. Tech Stack

* **Language & Framework:** Java 21, Spring Boot 3.4, Spring Cloud 2024 (Gateway, OpenFeign)
* **Databases & Migrations:** PostgreSQL 16 (4 isolated databases), Flyway
* **Caching & Distributed Locking:** Redis 7, Redisson, Spring Data Redis
* **Messaging:** Apache Kafka (KRaft mode), Spring Kafka (Transactional Outbox + Blocking Retry + Per-Service DLT)
* **Resilience:** Resilience4j (Circuit Breaker & TimeLimiter)
* **Security:** Spring Security, HS256 JWT (Gateway-terminated verification)
* **Testing:** JUnit 5, Awaitility, Testcontainers (PostgreSQL, Redis, Kafka), Cross-Service E2E Suite
* **Containerization & Packaging:** Docker multi-stage builds, Docker Compose, OpenAPI / Swagger 3
