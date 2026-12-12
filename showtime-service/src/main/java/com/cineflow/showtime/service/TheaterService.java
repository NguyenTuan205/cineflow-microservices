package com.cineflow.showtime.service;

import com.cineflow.showtime.dto.TheaterRequest;
import com.cineflow.showtime.dto.TheaterResponse;
import com.cineflow.showtime.entity.Theater;
import com.cineflow.showtime.exception.ResourceNotFoundException;
import com.cineflow.showtime.repository.TheaterRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@RequiredArgsConstructor
public class TheaterService {

    private final TheaterRepository theaterRepository;

    @Transactional
    public TheaterResponse create(TheaterRequest request) {
        Theater theater = Theater.builder()
                .name(request.name().trim())
                .address(request.address().trim())
                .build();
        return TheaterResponse.from(theaterRepository.save(theater));
    }

    @Transactional(readOnly = true)
    public List<TheaterResponse> getAll() {
        return theaterRepository.findAll().stream()
                .map(TheaterResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public TheaterResponse getById(Long id) {
        return TheaterResponse.from(findTheaterOrThrow(id));
    }

    @Transactional
    public TheaterResponse update(Long id, TheaterRequest request) {
        Theater theater = findTheaterOrThrow(id);
        theater.setName(request.name().trim());
        theater.setAddress(request.address().trim());
        return TheaterResponse.from(theaterRepository.save(theater));
    }

    @Transactional
    public void delete(Long id) {
        Theater theater = findTheaterOrThrow(id);
        theaterRepository.delete(theater);
    }

    private Theater findTheaterOrThrow(Long id) {
        return theaterRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Theater not found with id: " + id));
    }
}
