package com.cineflow.booking.dto;

import com.cineflow.booking.config.TimeZoneConfig;
import com.cineflow.booking.entity.Booking;
import com.cineflow.booking.entity.BookingStatus;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public record BookingResponse(
        UUID bookingId,
        Long showtimeId,
        Long userId,
        BigDecimal totalAmount,
        BookingStatus status,
        OffsetDateTime expiresAt,
        OffsetDateTime createdAt,
        List<BookingItemResponse> items
) {
    public static BookingResponse from(Booking booking) {
        return new BookingResponse(
                booking.getId(),
                booking.getShowtimeId(),
                booking.getUserId(),
                booking.getTotalAmount(),
                booking.getStatus(),
                TimeZoneConfig.toVietnamTime(booking.getExpiresAt()),
                TimeZoneConfig.toVietnamTime(booking.getCreatedAt()),
                booking.getItems().stream()
                        .map(BookingItemResponse::from)
                        .toList()
        );
    }
}
