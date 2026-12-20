# CineFlow Microservices

An event-driven cinema ticket booking platform built with **Java 21**, **Spring Boot 3.4**, **Spring Cloud**, **PostgreSQL**, **Redis (Redisson)**, and **Apache Kafka (KRaft)**. Focused on three practical backend challenges: **handling concurrent seat bookings**, **managing 10-minute seat holds**, and **keeping payments and events idempotent**.

For the full system architecture, database ERD, and booking & payment flow diagrams, see **[PROJECT_DESIGN.md](./PROJECT_DESIGN.md)**.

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

    Booking <-->|"Kafka Events"| Kafka[["Apache Kafka (KRaft)"]]
    Payment <-->|"Kafka Events"| Kafka
    Kafka -->|"Confirmed / Cancelled / Expired"| Showtime
    Kafka -->|"Confirmed / Cancelled / Refunded"| Noti["Notification Service (:8085)"]

    Auth --> DB1[("auth_db")]
    Showtime --> DB2[("showtime_db")]
    Booking --> DB3[("booking_db")]
    Payment --> DB4[("payment_db")]
```

### Core Engineering Highlights

- **Concurrent Seat Booking & Deadlock Prevention:** Sorts seat IDs from lowest to highest before taking a short-lived `RedissonMultiLock` (5s TTL, fail-open if Redis is down), backed by PostgreSQL Optimistic Locking and a unique `(showtime_id, seat_id)` rule.
- **10-Minute Seat Hold & Anti-Hoarding:** Saves the 10-minute `Seat Hold` in the database (`PENDING` `Booking` + `LOCKED` `Showtime Seat` with expiry time) instead of keeping a Redis lock for 10 minutes; includes a batch expiry job, lazy expiry check, and anti-hoarding cooldowns.
- **Payment & Event Idempotency:** Checks `Idempotency-Key` on `POST /api/v1/payments` with a unique database constraint to prevent double charges on retries, and skips already-processed Kafka events in consumers.

---

## Project Structure

```text
cineflow-microservices/
├── api-gateway/           # Spring Cloud Gateway (JWT check, RBAC, routing)
├── auth-service/          # User registration, login, admin seed, JWT creation
├── showtime-service/      # Movies, theaters, rooms, Showtimes, Showtime Seats
├── booking-service/       # Seat Hold, Booking status, Redisson lock, expiry job
├── payment-service/       # Mock Payment handling, Idempotency-Key
├── notification-service/  # Stateless Kafka consumer for ticket notices
├── common-events/         # Shared Java record event contracts & topic names
├── frontend/              # React 19 + TypeScript + Vite SPA (Editorial Landing Page, Three.js hero, Dark/Light, Admin Console)
├── e2e-tests/             # Cross-service Testcontainers E2E suite (Postgres, Redis, Kafka)
├── infra/
│   ├── postgres/          # Multi-database init script (4 separate DBs)
│   └── seed-demo.ps1      # Idempotent PowerShell demo seeder (30 movies with posters/backdrops, 3 theaters, 180 showtimes)
├── docker-compose.yml     # Full-stack Compose setup with develop.watch auto-rebuild rules
├── docker-compose.dev.yml # Dev override for instant Frontend Vite HMR (:5173)
└── PROJECT_DESIGN.md      # System architecture, ERD, and flow diagrams
```

---

## Quick Start (One Command with Docker Compose)

### 1. Configure Environment Variables

Copy `.env.example` to `.env` and fill in your credentials:

```bash
cp .env.example .env
```

Key variables in `.env`:
- `POSTGRES_USER`, `POSTGRES_PASSWORD`, `POSTGRES_DB` (required by PostgreSQL container)
- `JWT_SECRET`, `JWT_EXPIRATION_SECONDS`
- `ADMIN_SEED_ENABLED`, `ADMIN_SEED_EMAIL`, `ADMIN_SEED_PASSWORD`, `ADMIN_SEED_FULL_NAME`
- `GATEWAY_PORT` (default `8086`), `FRONTEND_PORT` (default `3000`), `RATE_LIMIT_<AUTH|SHOWTIME|BOOKING|PAYMENT>_<REPLENISH_RATE|BURST_CAPACITY>`, `RATE_LIMIT_REDIS_TIMEOUT` (API Gateway Redis token-bucket rate limiter)
- `TRACING_SAMPLING_PROBABILITY` (default `1.0` for local/demo Zipkin tracing)

### 2. Start the Full Stack

```bash
docker compose up -d --build --wait
```

This builds multi-stage Docker images for all 6 microservices plus the Nginx frontend and starts the full 11-container stack (`postgres`, `redis`, `kafka`, `zipkin`, `auth-service`, `showtime-service`, `booking-service`, `payment-service`, `notification-service`, `api-gateway`, and `frontend`).

- **Frontend UI:** `http://localhost:3000` (configurable via `FRONTEND_PORT`)
- **API Gateway:** `http://localhost:8086` (configurable via `GATEWAY_PORT`, e.g., `GATEWAY_PORT=18080`)
- **PostgreSQL (host port):** `localhost:5434` (`auth_db`, `showtime_db`, `booking_db`, `payment_db`)
- **Redis:** `localhost:6379`
- **Kafka (host listener):** `localhost:9092` (containers communicate internally via `kafka:29092`)
- **Zipkin UI:** `http://localhost:9411`

### Seed Demo Catalog & Hot Reload Development

Populate 30 sample Movies (with curated `posterUrl` & `backdropUrl` imagery), 3 Theaters, 9 Screen Rooms, and 180 upcoming Showtimes (idempotent — automatically backfills missing media URLs on re-run):

```powershell
powershell -ExecutionPolicy Bypass -File infra/seed-demo.ps1
```

- **Auto-rebuild any service on save (Docker Compose Watch):**
  ```bash
  docker compose up --watch
  ```
  Watches `src/` & `pom.xml` of all 6 Java services (plus `common-events/src` and `frontend/src`) and rebuilds only the changed service automatically.
- **Instant Frontend HMR (Vite Dev Server on `:5173`):**
  ```bash
  # Native local (fastest on Windows):
  cd frontend && npm install && npm run dev

  # Or inside Docker via dev override:
  docker compose -f docker-compose.yml -f docker-compose.dev.yml up -d frontend
  ```

### Inspecting End-to-End Saga Traces in Zipkin

All six services run Micrometer Tracing (Brave) with W3C `traceparent` propagation across HTTP, OpenFeign, Spring Kafka, and PostgreSQL Transactional Outbox relays (`booking_db.outbox_events` and `payment_db.outbox_events`):

1. Run a Booking + Payment walkthrough against `API Gateway`, then open **`http://localhost:9411`**.
2. Click **Run Query** (or filter by `serviceName=api-gateway` or `serviceName=payment-service`).
3. Open a Payment trace to inspect a single `traceId` spanning `api-gateway -> payment-service -> payment.outbox.relay -> kafka -> booking-service -> booking.outbox.relay -> showtime-service / notification-service`.
4. Console logs across all six containers print `[serviceName,traceId,spanId]` so you can grep any `traceId` across Docker logs.

### Local IDE Development (Infrastructure Only)

If you prefer running microservices from your IDE while keeping infrastructure in Docker:

```bash
docker compose up -d postgres redis kafka zipkin --wait
```

---

## End-to-End API Walkthrough

All public requests go through `API Gateway` (`http://localhost:8086`):

1. **Login as Seeded `ADMIN` `User`:**
   ```bash
   curl -s -X POST http://localhost:8086/api/v1/auth/login \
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
   curl -s -X POST http://localhost:8086/api/v1/bookings \
     -H "Authorization: Bearer <customer_jwt>" \
     -H "Content-Type: application/json" \
     -d '{"showtimeId":1,"seatIds":[1,2]}'
   ```
5. **Submit Idempotent `Payment`:**
   ```bash
   curl -s -X POST http://localhost:8086/api/v1/payments \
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

### Full Maven Reactor Suite (`162` tests, `0` failures, `0` errors, `0` skipped)

| Module | Tests Run | Passed | Time | Scope |
| :--- | :---: | :---: | :---: | :--- |
| `common-events` | 36 | 36 | 2.140 s | Event serialization, topic & DLT naming |
| `api-gateway` | 11 | 11 | 18.193 s | JWT verification, RBAC, `/internal/**` block, CORS, Redis rate limiter (`429`/fail-open), W3C `traceparent` |
| `auth-service` | 9 | 9 | 13.843 s | Registration, login, admin seed, `/auth/me` |
| `showtime-service` | 30 | 30 | 35.396 s | Catalog CRUD + poster/backdrop media URLs, `@Version` holds, Redis cache, Kafka DLQ |
| `booking-service` | 40 | 40 | 50.307 s | MultiLock concurrency, fail-open, expiry + Observation, anti-hoarding, Outbox `traceparent`, DLT |
| `payment-service` | 21 | 21 | 34.797 s | `Idempotency-Key` concurrency, Outbox `traceparent`, refunds, DLT |
| `notification-service` | 6 | 6 | 22.120 s | Ticket/cancellation/refund consumers & DLT |
| `e2e-tests` | 9 | 9 | 49.457 s | Full 6-service in-JVM E2E suite (Saga, concurrency, rate limiting `429`, end-to-end `traceId`) |

### Frontend Test Suite (`109` Vitest tests across `22` files, `0` failures)

Covers `LandingPage` (Hero 3D fallback, Featured Spotlight auto-slide & controls, Now Showing poster marquee, Upcoming Showtimes, Our Theaters), `<MoviePoster>`, `MoviesPage`, `ShowtimeSeatPage` (dynamic seat matrix, 8-seat limit, `409` conflict recovery), `CheckoutPage` (countdown, `Idempotency-Key` retry), `MyBookingsPage` (QR ticket), `AdminPage` (Movies + media URL preview, Theaters/Rooms, Showtimes), `ThemeProvider` (Dark/Light), and `CinemaHeroCanvas`.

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
# Run the full 8-module test suite (requires Docker running; start Redis for api-gateway health check)
docker compose up -d redis --wait
./mvnw test

# Run only the cross-service E2E suite
./mvnw test -pl e2e-tests

# Run the frontend typecheck, unit/integration tests, and production build
cd frontend && npm run typecheck && npm test && npm run build
```
