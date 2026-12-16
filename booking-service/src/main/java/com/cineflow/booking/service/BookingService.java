package com.cineflow.booking.service;

import com.cineflow.booking.config.BookingProperties;
import com.cineflow.booking.config.TimeZoneConfig;
import com.cineflow.booking.dto.BookingResponse;
import com.cineflow.booking.dto.CreateBookingRequest;
import com.cineflow.booking.dto.HoldSeatsRequest;
import com.cineflow.booking.dto.HoldSeatsResponse;
import com.cineflow.booking.entity.Booking;
import com.cineflow.booking.entity.BookingItem;
import com.cineflow.booking.entity.BookingStatus;
import com.cineflow.booking.exception.BookingAccessDeniedException;
import com.cineflow.booking.exception.BookingRateLimitExceededException;
import com.cineflow.booking.exception.BookingStateConflictException;
import com.cineflow.booking.exception.InvalidBookingRequestException;
import com.cineflow.booking.exception.ResourceNotFoundException;
import com.cineflow.booking.repository.BookingRepository;
import com.cineflow.booking.service.client.ShowtimeHoldClient;
import com.cineflow.common.event.BookingCancelledEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class BookingService {

    private static final String EVENT_TYPE_BOOKING_CANCELLED = "BOOKING_CANCELLED";
    private static final String CANCEL_REASON_USER = "USER_CANCELLED";

    private final BookingProperties bookingProperties;
    private final SeatLockManager seatLockManager;
    private final ShowtimeHoldClient showtimeHoldClient;
    private final BookingPersistenceService bookingPersistenceService;
    private final BookingRepository bookingRepository;
    private final BookingOutboxWriter bookingOutboxWriter;

    @Transactional(readOnly = true)
    public BookingResponse getBookingById(Long userId, UUID bookingId) {
        validateUserId(userId);
        Booking booking = bookingRepository.findWithItemsById(bookingId)
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found with id: " + bookingId));
        if (!booking.getUserId().equals(userId)) {
            throw new BookingAccessDeniedException("You do not have permission to access booking: " + bookingId);
        }
        return BookingResponse.from(booking);
    }

    @Transactional(readOnly = true)
    public List<BookingResponse> getUserBookings(Long userId, BookingStatus status) {
        validateUserId(userId);
        List<Booking> bookings = status == null
                ? bookingRepository.findByUserIdOrderByCreatedAtDesc(userId)
                : bookingRepository.findByUserIdAndStatusOrderByCreatedAtDesc(userId, status);
        return bookings.stream()
                .map(BookingResponse::from)
                .toList();
    }

    @Transactional
    public BookingResponse cancelBooking(Long userId, UUID bookingId) {
        validateUserId(userId);
        Booking booking = bookingRepository.findByIdForUpdate(bookingId)
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found with id: " + bookingId));
        if (!booking.getUserId().equals(userId)) {
            throw new BookingAccessDeniedException("You do not have permission to cancel booking: " + bookingId);
        }

        Instant now = Instant.now();
        if (booking.getStatus() != BookingStatus.PENDING || now.isAfter(booking.getExpiresAt())) {
            throw new BookingStateConflictException(
                    "Booking " + bookingId + " cannot be cancelled in status " + booking.getStatus()
            );
        }

        booking.setStatus(BookingStatus.CANCELLED);
        bookingRepository.save(booking);

        List<Long> showtimeSeatIds = booking.getItems().stream()
                .map(BookingItem::getShowtimeSeatId)
                .toList();

        UUID eventId = UUID.randomUUID();
        BookingCancelledEvent cancelledEvent = new BookingCancelledEvent(
                eventId,
                booking.getId(),
                booking.getShowtimeId(),
                booking.getUserId(),
                showtimeSeatIds,
                CANCEL_REASON_USER,
                now
        );
        bookingOutboxWriter.record(eventId, booking.getId(), EVENT_TYPE_BOOKING_CANCELLED, cancelledEvent, now);

        return BookingResponse.from(booking);
    }

    public BookingResponse createBooking(Long userId, CreateBookingRequest request) {
        validateUserId(userId);
        List<Long> sortedSeatIds = validateAndSortSeatIds(request.seatIds());
        enforceAntiHoardingPolicy(userId, request.showtimeId());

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

    private void enforceAntiHoardingPolicy(Long userId, Long showtimeId) {
        BookingProperties.AntiHoardingProperties policy = bookingProperties.antiHoarding();
        BookingRepository.ExpiredBookingStats stats = bookingRepository.findExpiredBookingStats(userId, showtimeId);
        if (stats == null || stats.getExpiredCount() == 0) {
            return;
        }
        if (stats.getExpiredCount() >= policy.maxExpiredPerShowtime()) {
            throw new BookingRateLimitExceededException(
                    "Maximum number of expired bookings reached for this showtime"
            );
        }
        Instant latestExpiresAt = stats.getLatestExpiresAt();
        if (latestExpiresAt != null && latestExpiresAt.plus(policy.cooldownDuration()).isAfter(Instant.now())) {
            throw new BookingRateLimitExceededException(
                    "Please wait before booking seats for this showtime again after a recent expiration"
            );
        }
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
