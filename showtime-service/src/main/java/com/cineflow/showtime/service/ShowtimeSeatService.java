package com.cineflow.showtime.service;

import com.cineflow.showtime.config.TimeZoneConfig;
import com.cineflow.showtime.dto.HoldSeatsRequest;
import com.cineflow.showtime.dto.HoldSeatsResponse;
import com.cineflow.showtime.dto.ShowtimeSeatResponse;
import com.cineflow.showtime.entity.SeatStatus;
import com.cineflow.showtime.entity.Showtime;
import com.cineflow.showtime.entity.ShowtimeSeat;
import com.cineflow.showtime.exception.ResourceNotFoundException;
import com.cineflow.showtime.exception.SeatUnavailableException;
import com.cineflow.showtime.repository.ShowtimeRepository;
import com.cineflow.showtime.repository.ShowtimeSeatRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class ShowtimeSeatService {

    private final ShowtimeRepository showtimeRepository;
    private final ShowtimeSeatRepository showtimeSeatRepository;

    @Transactional(readOnly = true)
    public List<ShowtimeSeatResponse> getSeatsByShowtime(Long showtimeId) {
        if (!showtimeRepository.existsById(showtimeId)) {
            throw new ResourceNotFoundException("Showtime not found with id: " + showtimeId);
        }
        Instant now = Instant.now();
        return showtimeSeatRepository.findByShowtimeIdOrderBySeatIdAsc(showtimeId).stream()
                .map(seat -> ShowtimeSeatResponse.from(seat, now))
                .toList();
    }

    @Transactional
    public HoldSeatsResponse holdSeats(Long showtimeId, HoldSeatsRequest request) {
        Showtime showtime = showtimeRepository.findById(showtimeId)
                .orElseThrow(() -> new ResourceNotFoundException("Showtime not found with id: " + showtimeId));

        List<Long> uniqueSeatIds = request.seatIds().stream()
                .distinct()
                .sorted()
                .toList();

        List<ShowtimeSeat> targetSeats = showtimeSeatRepository
                .findByShowtimeIdAndSeatIdIn(showtimeId, uniqueSeatIds)
                .stream()
                .sorted(Comparator.comparing(seat -> seat.getSeat().getId()))
                .toList();

        if (targetSeats.size() != uniqueSeatIds.size()) {
            throw new ResourceNotFoundException("One or more requested seats do not exist for showtime " + showtimeId);
        }

        Instant now = Instant.now();
        List<String> unavailableSeats = targetSeats.stream()
                .filter(seat -> !seat.isAvailableForHold(now))
                .map(ShowtimeSeat::getSeatCode)
                .toList();

        if (!unavailableSeats.isEmpty()) {
            throw new SeatUnavailableException(
                    "Seats are no longer available: " + String.join(", ", unavailableSeats)
            );
        }

        Instant lockExpiresAt = request.lockExpiresAt().toInstant();
        for (ShowtimeSeat seat : targetSeats) {
            seat.setStatus(SeatStatus.LOCKED);
            seat.setLockedByBookingId(request.bookingId());
            seat.setLockedByUserId(request.userId());
            seat.setLockExpiresAt(lockExpiresAt);
        }

        // Flush immediately inside the transaction so @Version conflicts surface as ObjectOptimisticLockingFailureException
        showtimeSeatRepository.saveAllAndFlush(targetSeats);

        BigDecimal seatPrice = showtime.getBasePrice();
        BigDecimal totalAmount = seatPrice.multiply(BigDecimal.valueOf(targetSeats.size()));

        List<HoldSeatsResponse.HeldSeatItem> heldItems = targetSeats.stream()
                .map(seat -> new HoldSeatsResponse.HeldSeatItem(
                        seat.getId(),
                        seat.getSeat().getId(),
                        seat.getSeatCode(),
                        seatPrice
                ))
                .collect(Collectors.toList());

        return new HoldSeatsResponse(
                showtimeId,
                request.bookingId(),
                TimeZoneConfig.toVietnamTime(lockExpiresAt),
                totalAmount,
                heldItems
        );
    }
}
