package com.cineflow.showtime.dto;

import jakarta.validation.constraints.NotBlank;

public record ScreenRoomRequest(
        @NotBlank(message = "Room name must not be blank")
        String name
) {
}
