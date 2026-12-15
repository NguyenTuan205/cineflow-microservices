CREATE TABLE payments (
    id              UUID           PRIMARY KEY,
    booking_id      UUID           NOT NULL,
    user_id         BIGINT         NOT NULL,
    idempotency_key VARCHAR(100)   NOT NULL UNIQUE,
    request_hash    VARCHAR(64)    NOT NULL,
    amount          NUMERIC(12, 2) NOT NULL,
    status          VARCHAR(20)    NOT NULL,
    failure_reason  VARCHAR(255),
    created_at      TIMESTAMPTZ    NOT NULL DEFAULT NOW(),
    updated_at      TIMESTAMPTZ    NOT NULL DEFAULT NOW()
);

CREATE TABLE outbox_events (
    id             UUID         PRIMARY KEY,
    aggregate_type VARCHAR(50)  NOT NULL,
    aggregate_id   VARCHAR(100) NOT NULL,
    event_type     VARCHAR(100) NOT NULL,
    payload        JSONB        NOT NULL,
    status         VARCHAR(20)  NOT NULL DEFAULT 'NEW',
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE UNIQUE INDEX uq_payments_booking_settled
    ON payments (booking_id)
    WHERE status IN ('SUCCESS', 'REFUNDED');

CREATE INDEX idx_payments_booking_id ON payments (booking_id);
CREATE INDEX idx_payments_user_id_created_at ON payments (user_id, created_at DESC);
CREATE INDEX idx_outbox_events_status_created_at ON outbox_events (status, created_at);
