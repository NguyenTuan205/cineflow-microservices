package com.cineflow.showtime.dto;

import jakarta.validation.constraints.NotBlank;

public record TheaterRequest(
        @NotBlank(message = "Theater name must not be blank")
        String name,

        @NotBlank(message = "Theater address must not be blank")
        String address
) {
}
