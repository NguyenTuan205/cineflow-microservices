package com.cineflow.booking.dto;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public record HoldSeatsRequest(
        UUID bookingId,
        Long userId,
        List<Long> seatIds,
        OffsetDateTime lockExpiresAt
) {
}
