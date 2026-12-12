package com.cineflow.showtime.dto;

import com.cineflow.showtime.config.TimeZoneConfig;
import com.cineflow.showtime.entity.Theater;

import java.time.OffsetDateTime;

public record TheaterResponse(
        Long id,
        String name,
        String address,
        OffsetDateTime createdAt
) {
    public static TheaterResponse from(Theater theater) {
        return new TheaterResponse(
                theater.getId(),
                theater.getName(),
                theater.getAddress(),
                TimeZoneConfig.toVietnamTime(theater.getCreatedAt())
        );
    }
}
