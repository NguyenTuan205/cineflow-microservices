package com.cineflow.showtime.dto;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public record HoldSeatsRequest(
        @NotNull(message = "Booking ID is required")
        UUID bookingId,

        @NotNull(message = "User ID is required")
        Long userId,

        @NotEmpty(message = "Seat IDs must not be empty")
        List<@NotNull(message = "Seat ID must not be null") Long> seatIds,

        @NotNull(message = "Lock expiration time is required")
        OffsetDateTime lockExpiresAt
) {
}
