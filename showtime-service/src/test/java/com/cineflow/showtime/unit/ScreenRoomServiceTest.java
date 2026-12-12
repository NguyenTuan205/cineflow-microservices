package com.cineflow.showtime.unit;

import com.cineflow.showtime.dto.ScreenRoomRequest;
import com.cineflow.showtime.dto.ScreenRoomResponse;
import com.cineflow.showtime.entity.ScreenRoom;
import com.cineflow.showtime.entity.Seat;
import com.cineflow.showtime.entity.Theater;
import com.cineflow.showtime.exception.DuplicateResourceException;
import com.cineflow.showtime.exception.ResourceNotFoundException;
import com.cineflow.showtime.repository.ScreenRoomRepository;
import com.cineflow.showtime.repository.SeatRepository;
import com.cineflow.showtime.repository.TheaterRepository;
import com.cineflow.showtime.service.ScreenRoomService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ScreenRoomServiceTest {

    @Mock
    private TheaterRepository theaterRepository;

    @Mock
    private ScreenRoomRepository screenRoomRepository;

    @Mock
    private SeatRepository seatRepository;

    @InjectMocks
    private ScreenRoomService screenRoomService;

    @Captor
    private ArgumentCaptor<List<Seat>> seatsCaptor;

    @Test
    void shouldGenerate50SeatsFromA1ToE10WhenCreatingRoom() {
        Theater theater = Theater.builder().id(1L).name("CineFlow Q1").address("HCMC").build();
        when(theaterRepository.findById(1L)).thenReturn(Optional.of(theater));
        when(screenRoomRepository.existsByTheaterIdAndNameIgnoreCase(1L, "Room 01")).thenReturn(false);
        when(screenRoomRepository.save(any(ScreenRoom.class))).thenAnswer(inv -> {
            ScreenRoom room = inv.getArgument(0);
            room.setId(10L);
            return room;
        });

        ScreenRoomResponse response = screenRoomService.createRoom(1L, new ScreenRoomRequest("Room 01"));

        assertThat(response.id()).isEqualTo(10L);
        assertThat(response.totalSeats()).isEqualTo(50);

        verify(seatRepository).saveAll(seatsCaptor.capture());
        List<Seat> savedSeats = seatsCaptor.getValue();
        assertThat(savedSeats).hasSize(50);
        assertThat(savedSeats.getFirst().getSeatCode()).isEqualTo("A1");
        assertThat(savedSeats.getLast().getSeatCode()).isEqualTo("E10");
    }

    @Test
    void shouldThrowDuplicateExceptionWhenRoomNameAlreadyExistsInTheater() {
        Theater theater = Theater.builder().id(1L).name("CineFlow Q1").address("HCMC").build();
        when(theaterRepository.findById(1L)).thenReturn(Optional.of(theater));
        when(screenRoomRepository.existsByTheaterIdAndNameIgnoreCase(1L, "Room 01")).thenReturn(true);

        assertThatThrownBy(() -> screenRoomService.createRoom(1L, new ScreenRoomRequest("Room 01")))
                .isInstanceOf(DuplicateResourceException.class);

        verify(screenRoomRepository, never()).save(any());
        verify(seatRepository, never()).saveAll(any());
    }

    @Test
    void shouldThrowNotFoundWhenTheaterDoesNotExist() {
        when(theaterRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> screenRoomService.createRoom(99L, new ScreenRoomRequest("Room 01")))
                .isInstanceOf(ResourceNotFoundException.class);
    }
}
