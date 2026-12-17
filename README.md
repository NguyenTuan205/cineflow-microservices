# CineFlow Microservices

An event-driven cinema ticket booking platform built with **Java 21**, **Spring Boot 3.4**, **Spring Cloud**, **PostgreSQL**, **Redis (Redisson)**, and **Apache Kafka (KRaft)**. Designed to solve high-concurrency seat contention, distributed transactions across isolated databases, `Late Payment` compensation, and end-to-end idempotency.

For full system architecture, database-per-service ERD, Saga sequence diagrams, and ADR trade-offs, see **[PROJECT_DESIGN.md](./PROJECT_DESIGN.md)**.

---

## Architecture Overview

```mermaid
flowchart LR
    Client["Client"] --> GW["API Gateway (:8080)\nJWT Auth & Routing"]

    GW --> Auth["Auth Service (:8081)"]
    GW --> Showtime["Showtime Service (:8082)"]
    GW --> Booking["Booking Service (:8083)"]
    GW --> Payment["Payment Service (:8084)"]

    Booking -->|"Internal Seat Hold\n(Optimistic Lock)"| Showtime
    Showtime -.-> Redis[("Redis\nCatalog Cache")]
    Booking -.-> RedisLock[("Redis\nShort-Lived MultiLock")]

    Booking <-->|"Outbox + Saga"| Kafka[["Apache Kafka (KRaft)"]]
    Payment <-->|"Outbox + Saga"| Kafka
    Kafka -->|"Confirmed / Cancelled / Expired"| Showtime
    Kafka -->|"Confirmed / Cancelled / Refunded"| Noti["Notification Service (:8085)"]

    Auth --> DB1[("auth_db")]
    Showtime --> DB2[("showtime_db")]
    Booking --> DB3[("booking_db")]
    Payment --> DB4[("payment_db")]
```

### Core Engineering Highlights

- **Defense-in-Depth Concurrency Control:** Canonical seat-ID sorting + short-lived `RedissonMultiLock` (5s TTL, fail-open on Redis outage) backed by PostgreSQL Optimistic Locking and `UNIQUE(showtime_id, seat_id)`.
- **10-Minute Seat Hold Business Lease:** Modeled as persisted state (`PENDING` `Booking` + `LOCKED` `Showtime Seat` with expiration timestamp) rather than long-lived distributed locks; includes a skip-locked batch expiry job, lazy expiry takeover, and anti-hoarding cooldowns.
- **Two-Way Transactional Outbox & Choreography Saga:** Both `Booking Service` and `Payment Service` persist state changes and Outbox events in the same local transaction, eliminating dual-write bugs.
- **Retry-Friendly Payment Failure & Late Payment Compensation:** `FAILED` `Payment`s leave the `Booking` in `PENDING` for retry until cancellation or expiry. A `SUCCESS` `Payment` arriving after `Booking` expiration (`Late Payment`) triggers `payment.refund_requested` so `Payment Service` transitions the `Payment` to `REFUNDED`.
- **Idempotency & Consumer Resilience:** `Idempotency-Key` enforcement on `POST /api/v1/payments`, blocking exponential-backoff retries (`1s → 2s → 4s`) to preserve per-`Booking` ordering, and per-service Dead Letter Topics (`<topic>.<groupId>.dlt`).
- **Gateway-Terminated Security:** `API Gateway` validates HS256 JWTs, enforces `ADMIN` `Role` checks on catalog mutations, strips spoofed identity headers, and blocks external `/internal/**` access.

---

## Project Structure

```text
cineflow-microservices/
├── api-gateway/           # Spring Cloud Gateway (JWT verification, RBAC, routing)
├── auth-service/          # User registration, login, admin seeding, JWT issuance
├── showtime-service/      # Movies, theaters, rooms, Showtimes, Showtime Seats
├── booking-service/       # Seat Hold, Booking lifecycle, Redisson lock, Outbox, expiry job
├── payment-service/       # Mock Payment processing, Idempotency-Key, Outbox, refunds
├── notification-service/  # Stateless Kafka consumer for ticket & notice emission
├── common-events/         # Shared Java record event contracts & DLT naming helpers
├── e2e-tests/             # Cross-service Testcontainers E2E suite (Postgres, Redis, Kafka)
├── infra/postgres/        # Multi-database initialization script (4 isolated DBs)
├── docker-compose.yml     # Full-stack & infrastructure-only Compose definitions
└── PROJECT_DESIGN.md      # Detailed architecture, ERD, and Saga sequence diagrams
```

---

## Quick Start (One Command with Docker Compose)

### 1. Configure Environment Variables

Copy `.env.example` to `.env` and set your credentials (all defaults match local development):

```bash
cp .env.example .env
```

Key variables in `.env`:
- `POSTGRES_USER`, `POSTGRES_PASSWORD`, `POSTGRES_DB` (required by PostgreSQL container)
- `JWT_SECRET`, `JWT_EXPIRATION_SECONDS`
- `ADMIN_SEED_ENABLED`, `ADMIN_SEED_EMAIL`, `ADMIN_SEED_PASSWORD`, `ADMIN_SEED_FULL_NAME`

### 2. Start the Full Stack

```bash
docker compose up -d --build --wait
```

This builds multi-stage Docker images for all 6 microservices and starts the full 10-container stack (`postgres`, `redis`, `kafka`, `zipkin`, `auth-service`, `showtime-service`, `booking-service`, `payment-service`, `notification-service`, and `api-gateway`).

- **API Gateway:** `http://localhost:8080` (configurable via `GATEWAY_PORT`, e.g., `GATEWAY_PORT=18080`)
- **PostgreSQL (host port):** `localhost:5434` (`auth_db`, `showtime_db`, `booking_db`, `payment_db`)
- **Redis:** `localhost:6379`
- **Kafka (host listener):** `localhost:9092` (containers communicate internally via `kafka:29092`)
- **Zipkin UI:** `http://localhost:9411`

### Local IDE Development (Infrastructure Only)

If you prefer running microservices from your IDE while keeping infrastructure in Docker:

```bash
docker compose up -d postgres redis kafka zipkin --wait
```

---

## End-to-End API Walkthrough

All public requests go through `API Gateway` (`http://localhost:8080`):

1. **Login as Seeded `ADMIN` `User`:**
   ```bash
   curl -s -X POST http://localhost:8080/api/v1/auth/login \
     -H "Content-Type: application/json" \
     -d '{"email":"admin@cineflow.local","password":"<your_admin_password>"}'
   ```
2. **Create Movie, Theater, Screen Room, and `Showtime` (with `ADMIN` JWT):**
   - `POST /api/v1/movies`
   - `POST /api/v1/theaters`
   - `POST /api/v1/theaters/{theaterId}/rooms`
   - `POST /api/v1/showtimes` (auto-generates 50 `Showtime Seat`s `A1`–`E10`)
   - `GET /api/v1/showtimes/{showtimeId}/seats` (public, returns live seat statuses)
3. **Register & Login as `CUSTOMER` `User`:**
   - `POST /api/v1/auth/register`
   - `POST /api/v1/auth/login`
4. **Create `Booking` (10-minute `Seat Hold`):**
   ```bash
   curl -s -X POST http://localhost:8080/api/v1/bookings \
     -H "Authorization: Bearer <customer_jwt>" \
     -H "Content-Type: application/json" \
     -d '{"showtimeId":1,"seatIds":[1,2]}'
   ```
5. **Submit Idempotent `Payment`:**
   ```bash
   curl -s -X POST http://localhost:8080/api/v1/payments \
     -H "Authorization: Bearer <customer_jwt>" \
     -H "Idempotency-Key: 550e8400-e29b-41d4-a716-446655440000" \
     -H "Content-Type: application/json" \
     -d '{"bookingId":"<booking_uuid>","amount":240000.00,"simulateOutcome":"SUCCESS"}'
   ```
6. **Verify Saga Outcome:**
   - `GET /api/v1/bookings/{bookingId}` → `status: "CONFIRMED"`
   - `GET /api/v1/showtimes/{showtimeId}/seats` → selected seats are `"BOOKED"`

---

## Verified Test & Concurrency Results

All tests below were executed against real **PostgreSQL 16**, **Redis 7**, and **Apache Kafka** containers via **Testcontainers** (`./mvnw test -o` with local Redis running for `api-gateway` health check):

### Full Maven Reactor Suite (`142` tests, `0` failures, `0` errors, `0` skipped — `03:10 min`)

| Module | Tests Run | Passed | Time | Scope |
| :--- | :---: | :---: | :---: | :--- |
| `common-events` | 36 | 36 | 1.732 s | Event serialization, topic & DLT naming |
| `api-gateway` | 7 | 7 | 8.439 s | JWT verification, RBAC, `/internal/**` block, CORS |
| `auth-service` | 9 | 9 | 12.722 s | Registration, login, admin seed, `/auth/me` |
| `showtime-service` | 20 | 20 | 30.426 s | Catalog CRUD, `@Version` holds, Redis cache, Kafka DLQ |
| `booking-service` | 38 | 38 | 47.912 s | MultiLock concurrency, fail-open, expiry, anti-hoarding, Outbox, DLT |
| `payment-service` | 19 | 19 | 29.846 s | `Idempotency-Key` concurrency, Outbox, refunds, DLT |
| `notification-service` | 6 | 6 | 19.183 s | Ticket/cancellation/refund consumers & DLT |
| `e2e-tests` | 7 | 7 | 40.153 s | Full 6-service in-JVM E2E suite through `API Gateway` |

### Key Concurrency & E2E Benchmarks (Measured)

| Scenario | Test Class | Observed Result | Elapsed Time |
| :--- | :--- | :--- | :---: |
| **50-Thread Single-Seat Race** | `BookingConcurrencyIntegrationTest` | **1** `201 Created`, **49** `409 Conflict`, `0` double-bookings | 0.387 s *(3-test class)* |
| **20-Thread Reverse-Order Deadlock Check** (`[1,2]` vs `[2,1]`) | `BookingConcurrencyIntegrationTest` | **1** `201 Created`, **19** `409 Conflict`, `0` deadlocks | 0.387 s *(3-test class)* |
| **Payment `Idempotency-Key` Concurrency** | `PaymentIdempotencyAndConcurrencyIntegrationTest` | Single `Payment` persisted; safe replay (`200 OK`); mismatched payload rejected | 0.533 s *(6-test class)* |
| **20-User E2E Seat Race + 10-Thread Deadlock Check via Gateway** | `GatewaySecurityAndConcurrencyE2ETest` | **1** `201 Created` / **19** `409` (race); **1** `201` / **9** `409` (reverse order); `401`/`403` boundaries enforced | 31.82 s *(incl. 6-service boot)* |
| **E2E Happy-Path Saga** | `HappyPathSagaE2ETest` | `Booking` `CONFIRMED`, seats `BOOKED`, 1 `TICKET_ISSUED` notice | 1.217 s |
| **E2E Failure, Cancel & Late Payment Compensation** | `PaymentFailureCancelAndLatePaymentE2ETest` | `FAILED` keeps `PENDING`; cancel releases seats; `Late Payment` → `REFUNDED` | 4.460 s |

### Running Tests Locally

```bash
# Run the full 9-module test suite (requires Docker running; start Redis for api-gateway health check)
docker compose up -d redis --wait
./mvnw test

# Run only the cross-service E2E suite
./mvnw test -pl e2e-tests
```
