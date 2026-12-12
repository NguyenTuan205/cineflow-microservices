CREATE TABLE movies (
    id               BIGSERIAL PRIMARY KEY,
    title            VARCHAR(255) NOT NULL,
    duration_minutes INT          NOT NULL,
    genre            VARCHAR(100) NOT NULL,
    release_date     DATE         NOT NULL,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE TABLE theaters (
    id         BIGSERIAL PRIMARY KEY,
    name       VARCHAR(255) NOT NULL,
    address    VARCHAR(500) NOT NULL,
    created_at TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE TABLE screen_rooms (
    id          BIGSERIAL PRIMARY KEY,
    theater_id  BIGINT       NOT NULL REFERENCES theaters (id) ON DELETE CASCADE,
    name        VARCHAR(100) NOT NULL,
    total_seats INT          NOT NULL DEFAULT 50,
    CONSTRAINT uk_screen_rooms_theater_name UNIQUE (theater_id, name)
);

CREATE TABLE seats (
    id          BIGSERIAL PRIMARY KEY,
    room_id     BIGINT      NOT NULL REFERENCES screen_rooms (id) ON DELETE CASCADE,
    seat_code   VARCHAR(10) NOT NULL,
    row_label   VARCHAR(5)  NOT NULL,
    seat_number INT         NOT NULL,
    CONSTRAINT uk_seats_room_seat_code UNIQUE (room_id, seat_code)
);

CREATE TABLE showtimes (
    id         BIGSERIAL PRIMARY KEY,
    movie_id   BIGINT         NOT NULL REFERENCES movies (id) ON DELETE CASCADE,
    room_id    BIGINT         NOT NULL REFERENCES screen_rooms (id) ON DELETE CASCADE,
    start_time TIMESTAMPTZ    NOT NULL,
    base_price NUMERIC(12, 2) NOT NULL,
    created_at TIMESTAMPTZ    NOT NULL DEFAULT NOW()
);

CREATE TABLE showtime_seats (
    id                   BIGSERIAL PRIMARY KEY,
    showtime_id          BIGINT      NOT NULL REFERENCES showtimes (id) ON DELETE CASCADE,
    seat_id              BIGINT      NOT NULL REFERENCES seats (id) ON DELETE CASCADE,
    seat_code            VARCHAR(10) NOT NULL,
    status               VARCHAR(20) NOT NULL DEFAULT 'AVAILABLE',
    locked_by_booking_id UUID,
    locked_by_user_id    BIGINT,
    lock_expires_at      TIMESTAMPTZ,
    version              INT         NOT NULL DEFAULT 0,
    CONSTRAINT uk_showtime_seats_showtime_seat UNIQUE (showtime_id, seat_id)
);

CREATE INDEX idx_screen_rooms_theater_id ON screen_rooms (theater_id);
CREATE INDEX idx_seats_room_id ON seats (room_id);
CREATE INDEX idx_showtimes_movie_id ON showtimes (movie_id);
CREATE INDEX idx_showtimes_room_id ON showtimes (room_id);
CREATE INDEX idx_showtime_seats_showtime_id ON showtime_seats (showtime_id);
