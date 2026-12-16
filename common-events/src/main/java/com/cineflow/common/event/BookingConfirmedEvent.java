package com.cineflow.common.event;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record BookingConfirmedEvent(
        UUID eventId,
        UUID bookingId,
        Long showtimeId,
        Long userId,
        List<Long> showtimeSeatIds,
        List<String> seatCodes,
        BigDecimal totalAmount,
        Instant confirmedAt
) {
}
