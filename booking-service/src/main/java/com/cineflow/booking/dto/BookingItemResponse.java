package com.cineflow.booking.dto;

import com.cineflow.booking.entity.BookingItem;

import java.math.BigDecimal;

public record BookingItemResponse(
        Long showtimeSeatId,
        String seatCode,
        BigDecimal price
) {
    public static BookingItemResponse from(BookingItem item) {
        return new BookingItemResponse(
                item.getShowtimeSeatId(),
                item.getSeatCode(),
                item.getPrice()
        );
    }
}
