CREATE INDEX idx_bookings_user_showtime_status_expires_at
    ON bookings (user_id, showtime_id, status, expires_at DESC);
