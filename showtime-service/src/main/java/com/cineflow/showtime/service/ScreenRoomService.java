package com.cineflow.showtime.service;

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
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

@Service
@RequiredArgsConstructor
public class ScreenRoomService {

    private static final String[] ROW_LABELS = {"A", "B", "C", "D", "E"};
    private static final int SEATS_PER_ROW = 10;
    private static final int DEFAULT_TOTAL_SEATS = ROW_LABELS.length * SEATS_PER_ROW;

    private final TheaterRepository theaterRepository;
    private final ScreenRoomRepository screenRoomRepository;
    private final SeatRepository seatRepository;

    @Transactional
    public ScreenRoomResponse createRoom(Long theaterId, ScreenRoomRequest request) {
        Theater theater = theaterRepository.findById(theaterId)
                .orElseThrow(() -> new ResourceNotFoundException("Theater not found with id: " + theaterId));

        String roomName = request.name().trim();
        if (screenRoomRepository.existsByTheaterIdAndNameIgnoreCase(theaterId, roomName)) {
            throw new DuplicateResourceException("Screen room '" + roomName + "' already exists in theater " + theaterId);
        }

        ScreenRoom room = screenRoomRepository.save(ScreenRoom.builder()
                .theater(theater)
                .name(roomName)
                .totalSeats(DEFAULT_TOTAL_SEATS)
                .build());

        List<Seat> seats = new ArrayList<>(DEFAULT_TOTAL_SEATS);
        for (String rowLabel : ROW_LABELS) {
            for (int seatNumber = 1; seatNumber <= SEATS_PER_ROW; seatNumber++) {
                seats.add(Seat.builder()
                        .room(room)
                        .rowLabel(rowLabel)
                        .seatNumber(seatNumber)
                        .seatCode(rowLabel + seatNumber)
                        .build());
            }
        }
        seatRepository.saveAll(seats);

        return ScreenRoomResponse.from(room);
    }

    @Transactional(readOnly = true)
    public List<ScreenRoomResponse> getRoomsByTheater(Long theaterId) {
        if (!theaterRepository.existsById(theaterId)) {
            throw new ResourceNotFoundException("Theater not found with id: " + theaterId);
        }
        return screenRoomRepository.findByTheaterIdOrderByIdAsc(theaterId).stream()
                .map(ScreenRoomResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public ScreenRoomResponse getById(Long roomId) {
        ScreenRoom room = screenRoomRepository.findById(roomId)
                .orElseThrow(() -> new ResourceNotFoundException("Screen room not found with id: " + roomId));
        return ScreenRoomResponse.from(room);
    }
}
