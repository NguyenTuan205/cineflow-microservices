package com.cineflow.showtime.service;

import com.cineflow.showtime.dto.ShowtimeSeatResponse;
import com.cineflow.showtime.exception.ResourceNotFoundException;
import com.cineflow.showtime.repository.ShowtimeRepository;
import com.cineflow.showtime.repository.ShowtimeSeatRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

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
        return showtimeSeatRepository.findByShowtimeIdOrderBySeatIdAsc(showtimeId).stream()
                .map(ShowtimeSeatResponse::from)
                .toList();
    }
}
