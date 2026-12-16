package com.cineflow.common.event;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record BookingCancelledEvent(
        UUID eventId,
        UUID bookingId,
        Long showtimeId,
        Long userId,
        List<Long> showtimeSeatIds,
        String reason,
        Instant cancelledAt
) {
}
