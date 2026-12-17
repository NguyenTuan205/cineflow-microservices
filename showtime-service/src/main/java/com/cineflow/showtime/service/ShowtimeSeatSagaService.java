package com.cineflow.showtime.service;

import com.cineflow.common.event.BookingConfirmedEvent;
import com.cineflow.common.event.NonRetryableEventException;
import com.cineflow.showtime.entity.SeatStatus;
import com.cineflow.showtime.entity.ShowtimeSeat;
import com.cineflow.showtime.repository.ShowtimeSeatRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class ShowtimeSeatSagaService {

    private final ShowtimeSeatRepository showtimeSeatRepository;

    @Transactional
    public int confirmSeats(BookingConfirmedEvent event) {
        validateRequiredFields(event.showtimeId(), event.bookingId(), event.showtimeSeatIds(), "booking.confirmed");

        List<ShowtimeSeat> seats = showtimeSeatRepository.findByShowtimeIdAndIdIn(
                event.showtimeId(),
                event.showtimeSeatIds()
        );

        int updated = 0;
        for (ShowtimeSeat seat : seats) {
            if (seat.getStatus() == SeatStatus.LOCKED && event.bookingId().equals(seat.getLockedByBookingId())) {
                seat.setStatus(SeatStatus.BOOKED);
                seat.setLockExpiresAt(null);
                updated++;
            }
        }

        if (updated > 0) {
            showtimeSeatRepository.saveAllAndFlush(seats);
        }
        log.info("Confirmed {} showtime seats to BOOKED for bookingId={} showtimeId={}",
                updated, event.bookingId(), event.showtimeId());
        return updated;
    }

    @Transactional
    public int releaseSeats(Long showtimeId, UUID bookingId, List<Long> showtimeSeatIds, String reason) {
        validateRequiredFields(showtimeId, bookingId, showtimeSeatIds, "seat release");

        List<ShowtimeSeat> seats = showtimeSeatRepository.findByShowtimeIdAndIdIn(showtimeId, showtimeSeatIds);

        int updated = 0;
        for (ShowtimeSeat seat : seats) {
            if (seat.getStatus() == SeatStatus.LOCKED && bookingId.equals(seat.getLockedByBookingId())) {
                seat.setStatus(SeatStatus.AVAILABLE);
                seat.setLockedByBookingId(null);
                seat.setLockedByUserId(null);
                seat.setLockExpiresAt(null);
                updated++;
            }
        }

        if (updated > 0) {
            showtimeSeatRepository.saveAllAndFlush(seats);
        }
        log.info("Released {} showtime seats to AVAILABLE for bookingId={} showtimeId={} reason={}",
                updated, bookingId, showtimeId, reason);
        return updated;
    }

    private void validateRequiredFields(Long showtimeId, UUID bookingId, List<Long> showtimeSeatIds, String context) {
        if (showtimeId == null
                || bookingId == null
                || showtimeSeatIds == null
                || showtimeSeatIds.isEmpty()) {
            throw new NonRetryableEventException(
                    "Incomplete " + context + " payload: missing showtimeId, bookingId, or showtimeSeatIds"
            );
        }
    }
}
