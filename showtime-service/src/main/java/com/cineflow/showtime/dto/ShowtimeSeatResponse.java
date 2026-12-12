package com.cineflow.showtime.dto;

import com.cineflow.showtime.config.TimeZoneConfig;
import com.cineflow.showtime.entity.SeatStatus;
import com.cineflow.showtime.entity.ShowtimeSeat;

import java.time.OffsetDateTime;

public record ShowtimeSeatResponse(
        Long id,
        Long seatId,
        String seatCode,
        SeatStatus status,
        OffsetDateTime lockExpiresAt
) {
    public static ShowtimeSeatResponse from(ShowtimeSeat showtimeSeat) {
        return new ShowtimeSeatResponse(
                showtimeSeat.getId(),
                showtimeSeat.getSeat().getId(),
                showtimeSeat.getSeatCode(),
                showtimeSeat.getStatus(),
                TimeZoneConfig.toVietnamTime(showtimeSeat.getLockExpiresAt())
        );
    }
}
