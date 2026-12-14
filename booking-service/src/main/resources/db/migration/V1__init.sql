CREATE TABLE bookings (
    id           UUID           PRIMARY KEY,
    user_id      BIGINT         NOT NULL,
    showtime_id  BIGINT         NOT NULL,
    total_amount NUMERIC(12, 2) NOT NULL,
    status       VARCHAR(20)    NOT NULL DEFAULT 'PENDING',
    expires_at   TIMESTAMPTZ    NOT NULL,
    created_at   TIMESTAMPTZ    NOT NULL DEFAULT NOW()
);

CREATE TABLE booking_items (
    id               BIGSERIAL      PRIMARY KEY,
    booking_id       UUID           NOT NULL REFERENCES bookings (id) ON DELETE CASCADE,
    showtime_seat_id BIGINT         NOT NULL,
    seat_code        VARCHAR(10)    NOT NULL,
    price            NUMERIC(12, 2) NOT NULL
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

CREATE INDEX idx_bookings_user_id_created_at ON bookings (user_id, created_at DESC);
CREATE INDEX idx_bookings_status_expires_at ON bookings (status, expires_at);
CREATE INDEX idx_booking_items_booking_id ON booking_items (booking_id);
CREATE INDEX idx_outbox_events_status_created_at ON outbox_events (status, created_at);
