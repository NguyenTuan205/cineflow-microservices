package com.cineflow.showtime.controller;

import com.cineflow.showtime.dto.MovieRequest;
import com.cineflow.showtime.dto.MovieResponse;
import com.cineflow.showtime.service.MovieService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/movies")
@RequiredArgsConstructor
public class MovieController {

    private final MovieService movieService;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public MovieResponse createMovie(@Valid @RequestBody MovieRequest request) {
        return movieService.create(request);
    }

    @GetMapping
    public List<MovieResponse> listMovies() {
        return movieService.getAll();
    }

    @GetMapping("/{movieId}")
    public MovieResponse getMovie(@PathVariable Long movieId) {
        return movieService.getById(movieId);
    }

    @PutMapping("/{movieId}")
    public MovieResponse updateMovie(@PathVariable Long movieId, @Valid @RequestBody MovieRequest request) {
        return movieService.update(movieId, request);
    }

    @DeleteMapping("/{movieId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteMovie(@PathVariable Long movieId) {
        movieService.delete(movieId);
    }
}
