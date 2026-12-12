package com.cineflow.showtime.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

public record ShowtimeRequest(
        @NotNull(message = "Movie ID is required")
        Long movieId,

        @NotNull(message = "Room ID is required")
        Long roomId,

        @NotNull(message = "Start time is required")
        OffsetDateTime startTime,

        @NotNull(message = "Base price is required")
        @DecimalMin(value = "0.01", message = "Base price must be greater than 0")
        BigDecimal basePrice
) {
}
