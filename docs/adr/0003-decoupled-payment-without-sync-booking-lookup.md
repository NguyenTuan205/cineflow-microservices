---
status: accepted
---

# Decoupled Payment Processing Without Synchronous Booking Lookup

`Payment Service` accepts `bookingId`, `amount`, and `X-User-Id` directly on `POST /api/v1/payments` and records the mock `Payment` plus its Outbox Event (`PAYMENT_SUCCEEDED` or `PAYMENT_FAILED`) without making a synchronous HTTP/Feign call to `Booking Service` to verify Booking existence, ownership, amount, or expiry. Authoritative Booking state validation — including Late Payment detection and triggering `payment.refund_requested` — happens asynchronously in `Booking Service` via Kafka.

## Considered Options

- **Decoupled choreography (chosen):** Keeps `Payment Service` completely independent of `Booking Service` availability, matches the asynchronous Saga architecture, and makes the Late Payment compensation scenario deterministic and easy to demonstrate/test (e.g., paying for an already-`EXPIRED` Booking).
- **Synchronous Booking lookup via Feign:** Calls `GET /internal/bookings/{id}` before charging to read `totalAmount` and reject expired/invalid Bookings early, at the cost of tight runtime coupling back to `Booking Service` and making Late Payment harder to reproduce reliably outside narrow timing races.

## Consequences

- `Payment Service` stays resilient when `Booking Service` is slow or temporarily unavailable.
- `Booking Service` must treat incoming `PaymentSucceededEvent` messages as untrusted with respect to Booking lifecycle state (and optionally amount) and emit `payment.refund_requested` whenever the Booking is already `EXPIRED` or `CANCELLED`.
