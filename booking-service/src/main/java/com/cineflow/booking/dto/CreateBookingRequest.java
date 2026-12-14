package com.cineflow.booking.dto;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

public record CreateBookingRequest(
        @NotNull(message = "Showtime ID is required")
        Long showtimeId,

        @NotEmpty(message = "Seat IDs must not be empty")
        @Size(min = 1, max = 8, message = "A booking must contain between 1 and 8 seats")
        List<@NotNull(message = "Seat ID must not be null") Long> seatIds
) {
}
