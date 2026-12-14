package com.cineflow.showtime.unit;

import com.cineflow.showtime.dto.HoldSeatsRequest;
import com.cineflow.showtime.dto.HoldSeatsResponse;
import com.cineflow.showtime.dto.ShowtimeSeatResponse;
import com.cineflow.showtime.entity.Seat;
import com.cineflow.showtime.entity.SeatStatus;
import com.cineflow.showtime.entity.Showtime;
import com.cineflow.showtime.entity.ShowtimeSeat;
import com.cineflow.showtime.exception.ResourceNotFoundException;
import com.cineflow.showtime.exception.SeatUnavailableException;
import com.cineflow.showtime.repository.ShowtimeRepository;
import com.cineflow.showtime.repository.ShowtimeSeatRepository;
import com.cineflow.showtime.service.ShowtimeSeatService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ShowtimeSeatServiceTest {

    @Mock
    private ShowtimeRepository showtimeRepository;

    @Mock
    private ShowtimeSeatRepository showtimeSeatRepository;

    @InjectMocks
    private ShowtimeSeatService showtimeSeatService;

    @Test
    void shouldHoldAvailableSeatsAndCalculateTotalAmount() {
        Showtime showtime = Showtime.builder().id(1L).basePrice(new BigDecimal("90000.00")).build();
        ShowtimeSeat seatA1 = buildShowtimeSeat(101L, 1L, "A1", SeatStatus.AVAILABLE);
        ShowtimeSeat seatA2 = buildShowtimeSeat(102L, 2L, "A2", SeatStatus.AVAILABLE);

        when(showtimeRepository.findById(1L)).thenReturn(Optional.of(showtime));
        when(showtimeSeatRepository.findByShowtimeIdAndSeatIdIn(1L, List.of(1L, 2L)))
                .thenReturn(List.of(seatA2, seatA1));

        UUID bookingId = UUID.randomUUID();
        OffsetDateTime expiresAt = OffsetDateTime.now(ZoneOffset.ofHours(7)).plusMinutes(10);

        HoldSeatsResponse response = showtimeSeatService.holdSeats(
                1L,
                new HoldSeatsRequest(bookingId, 42L, List.of(2L, 1L, 2L), expiresAt)
        );

        assertThat(response.totalAmount()).isEqualByComparingTo("180000.00");
        assertThat(response.seats()).extracting(HoldSeatsResponse.HeldSeatItem::seatCode)
                .containsExactly("A1", "A2");
        assertThat(seatA1.getStatus()).isEqualTo(SeatStatus.LOCKED);
        assertThat(seatA1.getLockedByBookingId()).isEqualTo(bookingId);
        assertThat(seatA2.getStatus()).isEqualTo(SeatStatus.LOCKED);

        verify(showtimeSeatRepository).saveAllAndFlush(List.of(seatA1, seatA2));
    }

    @Test
    void shouldThrowSeatUnavailableWhenAnySeatHasActiveHold() {
        Showtime showtime = Showtime.builder().id(1L).basePrice(new BigDecimal("90000.00")).build();
        ShowtimeSeat seatA1 = buildShowtimeSeat(101L, 1L, "A1", SeatStatus.AVAILABLE);
        ShowtimeSeat seatA2 = buildHeldShowtimeSeat(102L, 2L, "A2", Instant.now().plusSeconds(300));

        when(showtimeRepository.findById(1L)).thenReturn(Optional.of(showtime));
        when(showtimeSeatRepository.findByShowtimeIdAndSeatIdIn(1L, List.of(1L, 2L)))
                .thenReturn(List.of(seatA1, seatA2));

        HoldSeatsRequest request = new HoldSeatsRequest(
                UUID.randomUUID(),
                42L,
                List.of(1L, 2L),
                OffsetDateTime.now(ZoneOffset.ofHours(7)).plusMinutes(10)
        );

        assertThatThrownBy(() -> showtimeSeatService.holdSeats(1L, request))
                .isInstanceOf(SeatUnavailableException.class)
                .hasMessageContaining("A2");

        verify(showtimeSeatRepository, never()).saveAllAndFlush(any());
    }

    @Test
    void shouldReclaimExpiredSeatHoldDuringHold() {
        Showtime showtime = Showtime.builder().id(1L).basePrice(new BigDecimal("90000.00")).build();
        ShowtimeSeat seatA1 = buildShowtimeSeat(101L, 1L, "A1", SeatStatus.AVAILABLE);
        ShowtimeSeat seatA2 = buildHeldShowtimeSeat(102L, 2L, "A2", Instant.now().minusSeconds(60));

        when(showtimeRepository.findById(1L)).thenReturn(Optional.of(showtime));
        when(showtimeSeatRepository.findByShowtimeIdAndSeatIdIn(1L, List.of(1L, 2L)))
                .thenReturn(List.of(seatA1, seatA2));

        UUID newBookingId = UUID.randomUUID();
        OffsetDateTime newExpiresAt = OffsetDateTime.now(ZoneOffset.ofHours(7)).plusMinutes(10);

        HoldSeatsResponse response = showtimeSeatService.holdSeats(
                1L,
                new HoldSeatsRequest(newBookingId, 99L, List.of(1L, 2L), newExpiresAt)
        );

        assertThat(response.totalAmount()).isEqualByComparingTo("180000.00");
        assertThat(seatA2.getStatus()).isEqualTo(SeatStatus.LOCKED);
        assertThat(seatA2.getLockedByBookingId()).isEqualTo(newBookingId);
        assertThat(seatA2.getLockedByUserId()).isEqualTo(99L);
        assertThat(seatA2.getLockExpiresAt()).isEqualTo(newExpiresAt.toInstant());

        verify(showtimeSeatRepository).saveAllAndFlush(List.of(seatA1, seatA2));
    }

    @Test
    void shouldThrowSeatUnavailableWhenSeatIsBooked() {
        Showtime showtime = Showtime.builder().id(1L).basePrice(new BigDecimal("90000.00")).build();
        ShowtimeSeat seatA1 = buildShowtimeSeat(101L, 1L, "A1", SeatStatus.BOOKED);

        when(showtimeRepository.findById(1L)).thenReturn(Optional.of(showtime));
        when(showtimeSeatRepository.findByShowtimeIdAndSeatIdIn(1L, List.of(1L)))
                .thenReturn(List.of(seatA1));

        HoldSeatsRequest request = new HoldSeatsRequest(
                UUID.randomUUID(),
                42L,
                List.of(1L),
                OffsetDateTime.now(ZoneOffset.ofHours(7)).plusMinutes(10)
        );

        assertThatThrownBy(() -> showtimeSeatService.holdSeats(1L, request))
                .isInstanceOf(SeatUnavailableException.class)
                .hasMessageContaining("A1");

        verify(showtimeSeatRepository, never()).saveAllAndFlush(any());
    }

    @Test
    void shouldProjectExpiredSeatHoldAsAvailableWhenListingSeats() {
        ShowtimeSeat availableSeat = buildShowtimeSeat(101L, 1L, "A1", SeatStatus.AVAILABLE);
        ShowtimeSeat expiredHeldSeat = buildHeldShowtimeSeat(102L, 2L, "A2", Instant.now().minusSeconds(30));
        Instant activeExpiry = Instant.now().plusSeconds(300);
        ShowtimeSeat activeHeldSeat = buildHeldShowtimeSeat(103L, 3L, "A3", activeExpiry);
        ShowtimeSeat bookedSeat = buildShowtimeSeat(104L, 4L, "A4", SeatStatus.BOOKED);

        when(showtimeRepository.existsById(1L)).thenReturn(true);
        when(showtimeSeatRepository.findByShowtimeIdOrderBySeatIdAsc(1L))
                .thenReturn(List.of(availableSeat, expiredHeldSeat, activeHeldSeat, bookedSeat));

        List<ShowtimeSeatResponse> responses = showtimeSeatService.getSeatsByShowtime(1L);

        assertThat(responses).hasSize(4);
        assertThat(responses.get(0).status()).isEqualTo(SeatStatus.AVAILABLE);
        assertThat(responses.get(1).status()).isEqualTo(SeatStatus.AVAILABLE);
        assertThat(responses.get(1).lockExpiresAt()).isNull();
        assertThat(responses.get(2).status()).isEqualTo(SeatStatus.LOCKED);
        assertThat(responses.get(2).lockExpiresAt()).isNotNull();
        assertThat(responses.get(3).status()).isEqualTo(SeatStatus.BOOKED);
    }

    @Test
    void shouldThrowNotFoundWhenRequestedSeatDoesNotBelongToShowtime() {
        Showtime showtime = Showtime.builder().id(1L).basePrice(new BigDecimal("90000.00")).build();
        when(showtimeRepository.findById(1L)).thenReturn(Optional.of(showtime));
        when(showtimeSeatRepository.findByShowtimeIdAndSeatIdIn(1L, List.of(1L, 999L)))
                .thenReturn(List.of(buildShowtimeSeat(101L, 1L, "A1", SeatStatus.AVAILABLE)));

        HoldSeatsRequest request = new HoldSeatsRequest(
                UUID.randomUUID(),
                42L,
                List.of(1L, 999L),
                OffsetDateTime.now(ZoneOffset.ofHours(7)).plusMinutes(10)
        );

        assertThatThrownBy(() -> showtimeSeatService.holdSeats(1L, request))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    private ShowtimeSeat buildShowtimeSeat(Long id, Long seatId, String seatCode, SeatStatus status) {
        return ShowtimeSeat.builder()
                .id(id)
                .seat(Seat.builder().id(seatId).seatCode(seatCode).build())
                .seatCode(seatCode)
                .status(status)
                .version(0)
                .build();
    }

    private ShowtimeSeat buildHeldShowtimeSeat(Long id, Long seatId, String seatCode, Instant lockExpiresAt) {
        return ShowtimeSeat.builder()
                .id(id)
                .seat(Seat.builder().id(seatId).seatCode(seatCode).build())
                .seatCode(seatCode)
                .status(SeatStatus.LOCKED)
                .lockedByBookingId(UUID.randomUUID())
                .lockedByUserId(10L)
                .lockExpiresAt(lockExpiresAt)
                .version(1)
                .build();
    }
}
