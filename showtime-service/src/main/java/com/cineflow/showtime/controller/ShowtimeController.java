package com.cineflow.showtime.controller;

import com.cineflow.showtime.dto.ShowtimeRequest;
import com.cineflow.showtime.dto.ShowtimeResponse;
import com.cineflow.showtime.dto.ShowtimeSeatResponse;
import com.cineflow.showtime.service.ShowtimeSeatService;
import com.cineflow.showtime.service.ShowtimeService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/showtimes")
@RequiredArgsConstructor
public class ShowtimeController {

    private final ShowtimeService showtimeService;
    private final ShowtimeSeatService showtimeSeatService;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ShowtimeResponse createShowtime(@Valid @RequestBody ShowtimeRequest request) {
        return showtimeService.create(request);
    }

    @GetMapping
    public List<ShowtimeResponse> listShowtimes(@RequestParam(required = false) Long movieId) {
        return showtimeService.getShowtimes(movieId);
    }

    @GetMapping("/{showtimeId}")
    public ShowtimeResponse getShowtime(@PathVariable Long showtimeId) {
        return showtimeService.getById(showtimeId);
    }

    @PutMapping("/{showtimeId}")
    public ShowtimeResponse updateShowtime(@PathVariable Long showtimeId, @Valid @RequestBody ShowtimeRequest request) {
        return showtimeService.update(showtimeId, request);
    }

    @DeleteMapping("/{showtimeId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteShowtime(@PathVariable Long showtimeId) {
        showtimeService.delete(showtimeId);
    }

    @GetMapping("/{showtimeId}/seats")
    public List<ShowtimeSeatResponse> listShowtimeSeats(@PathVariable Long showtimeId) {
        return showtimeSeatService.getSeatsByShowtime(showtimeId);
    }
}
