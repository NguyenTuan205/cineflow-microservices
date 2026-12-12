package com.cineflow.showtime.dto;

import com.cineflow.showtime.entity.ScreenRoom;

public record ScreenRoomResponse(
        Long id,
        Long theaterId,
        String name,
        Integer totalSeats
) {
    public static ScreenRoomResponse from(ScreenRoom room) {
        return new ScreenRoomResponse(
                room.getId(),
                room.getTheater().getId(),
                room.getName(),
                room.getTotalSeats()
        );
    }
}
