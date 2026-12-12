package com.cineflow.showtime.dto;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public record HoldSeatsResponse(
        Long showtimeId,
        UUID bookingId,
        OffsetDateTime lockExpiresAt,
        BigDecimal totalAmount,
        List<HeldSeatItem> seats
) {
    public record HeldSeatItem(
            Long showtimeSeatId,
            Long seatId,
            String seatCode,
            BigDecimal price
    ) {
    }
}
