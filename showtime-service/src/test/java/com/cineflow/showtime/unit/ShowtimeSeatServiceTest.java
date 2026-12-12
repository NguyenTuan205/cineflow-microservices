package com.cineflow.showtime.unit;

import com.cineflow.showtime.dto.HoldSeatsRequest;
import com.cineflow.showtime.dto.HoldSeatsResponse;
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
    void shouldThrowSeatUnavailableWhenAnySeatIsAlreadyLocked() {
        Showtime showtime = Showtime.builder().id(1L).basePrice(new BigDecimal("90000.00")).build();
        ShowtimeSeat seatA1 = buildShowtimeSeat(101L, 1L, "A1", SeatStatus.AVAILABLE);
        ShowtimeSeat seatA2 = buildShowtimeSeat(102L, 2L, "A2", SeatStatus.LOCKED);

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
}
