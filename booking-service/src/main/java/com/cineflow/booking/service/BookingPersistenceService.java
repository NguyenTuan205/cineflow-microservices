package com.cineflow.booking.service;

import com.cineflow.booking.dto.HoldSeatsResponse;
import com.cineflow.booking.entity.Booking;
import com.cineflow.booking.entity.BookingItem;
import com.cineflow.booking.entity.BookingStatus;
import com.cineflow.booking.repository.BookingRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class BookingPersistenceService {

    private final BookingRepository bookingRepository;

    @Transactional
    public Booking savePendingBooking(
            UUID bookingId,
            Long userId,
            Long showtimeId,
            Instant expiresAt,
            HoldSeatsResponse holdResponse
    ) {
        Booking booking = Booking.builder()
                .id(bookingId)
                .userId(userId)
                .showtimeId(showtimeId)
                .totalAmount(holdResponse.totalAmount())
                .status(BookingStatus.PENDING)
                .expiresAt(expiresAt)
                .build();

        for (HoldSeatsResponse.HeldSeatItem seat : holdResponse.seats()) {
            booking.addItem(BookingItem.builder()
                    .showtimeSeatId(seat.showtimeSeatId())
                    .seatCode(seat.seatCode())
                    .price(seat.price())
                    .build());
        }

        return bookingRepository.saveAndFlush(booking);
    }
}
