package com.cineflow.booking.service;

import com.cineflow.booking.config.BookingProperties;
import com.cineflow.booking.config.TimeZoneConfig;
import com.cineflow.booking.dto.BookingResponse;
import com.cineflow.booking.dto.CreateBookingRequest;
import com.cineflow.booking.dto.HoldSeatsRequest;
import com.cineflow.booking.dto.HoldSeatsResponse;
import com.cineflow.booking.entity.Booking;
import com.cineflow.booking.exception.InvalidBookingRequestException;
import com.cineflow.booking.service.client.ShowtimeHoldClient;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class BookingService {

    private final BookingProperties bookingProperties;
    private final SeatLockManager seatLockManager;
    private final ShowtimeHoldClient showtimeHoldClient;
    private final BookingPersistenceService bookingPersistenceService;

    public BookingResponse createBooking(Long userId, CreateBookingRequest request) {
        validateUserId(userId);
        List<Long> sortedSeatIds = validateAndSortSeatIds(request.seatIds());

        return seatLockManager.executeWithSeatLocks(
                request.showtimeId(),
                sortedSeatIds,
                () -> holdAndPersistBooking(userId, request.showtimeId(), sortedSeatIds)
        );
    }

    private BookingResponse holdAndPersistBooking(Long userId, Long showtimeId, List<Long> sortedSeatIds) {
        UUID bookingId = UUID.randomUUID();
        Instant expiresAt = Instant.now().plus(bookingProperties.seatHoldDuration());

        HoldSeatsRequest holdRequest = new HoldSeatsRequest(
                bookingId,
                userId,
                sortedSeatIds,
                TimeZoneConfig.toVietnamTime(expiresAt)
        );
        HoldSeatsResponse holdResponse = showtimeHoldClient.holdSeats(showtimeId, holdRequest);

        Instant persistedExpiresAt = holdResponse.lockExpiresAt() != null
                ? holdResponse.lockExpiresAt().toInstant()
                : expiresAt;

        Booking saved = bookingPersistenceService.savePendingBooking(
                bookingId,
                userId,
                showtimeId,
                persistedExpiresAt,
                holdResponse
        );
        return BookingResponse.from(saved);
    }

    private void validateUserId(Long userId) {
        if (userId == null || userId <= 0) {
            throw new InvalidBookingRequestException("Header 'X-User-Id' must be a positive number");
        }
    }

    private List<Long> validateAndSortSeatIds(List<Long> seatIds) {
        Set<Long> uniqueSeatIds = new HashSet<>(seatIds);
        if (uniqueSeatIds.size() != seatIds.size()) {
            throw new InvalidBookingRequestException("Seat IDs must not contain duplicates");
        }
        return seatIds.stream().sorted().toList();
    }
}
