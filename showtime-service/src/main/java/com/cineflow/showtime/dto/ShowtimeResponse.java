package com.cineflow.showtime.dto;

import com.cineflow.showtime.config.TimeZoneConfig;
import com.cineflow.showtime.entity.Showtime;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

public record ShowtimeResponse(
        Long id,
        Long movieId,
        String movieTitle,
        Long roomId,
        String roomName,
        Long theaterId,
        String theaterName,
        OffsetDateTime startTime,
        OffsetDateTime endTime,
        BigDecimal basePrice,
        OffsetDateTime createdAt
) {
    public static ShowtimeResponse from(Showtime showtime) {
        OffsetDateTime startTimeVn = TimeZoneConfig.toVietnamTime(showtime.getStartTime());
        OffsetDateTime endTimeVn = startTimeVn.plusMinutes(showtime.getMovie().getDurationMinutes());
        return new ShowtimeResponse(
                showtime.getId(),
                showtime.getMovie().getId(),
                showtime.getMovie().getTitle(),
                showtime.getRoom().getId(),
                showtime.getRoom().getName(),
                showtime.getRoom().getTheater().getId(),
                showtime.getRoom().getTheater().getName(),
                startTimeVn,
                endTimeVn,
                showtime.getBasePrice(),
                TimeZoneConfig.toVietnamTime(showtime.getCreatedAt())
        );
    }
}
