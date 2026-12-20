package com.cineflow.showtime.service;

import com.cineflow.showtime.config.RedisCacheConfig;
import com.cineflow.showtime.dto.MovieRequest;
import com.cineflow.showtime.dto.MovieResponse;
import com.cineflow.showtime.entity.Movie;
import com.cineflow.showtime.exception.ResourceNotFoundException;
import com.cineflow.showtime.repository.MovieRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.cache.annotation.Caching;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@RequiredArgsConstructor
public class MovieService {

    private final MovieRepository movieRepository;

    @Transactional
    @CacheEvict(cacheNames = RedisCacheConfig.CACHE_MOVIES, allEntries = true)
    public MovieResponse create(MovieRequest request) {
        Movie movie = new Movie();
        applyRequest(movie, request);
        return MovieResponse.from(movieRepository.save(movie));
    }

    @Transactional(readOnly = true)
    @Cacheable(cacheNames = RedisCacheConfig.CACHE_MOVIES, key = "'all'")
    public List<MovieResponse> getAll() {
        return movieRepository.findAll().stream()
                .map(MovieResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    @Cacheable(cacheNames = RedisCacheConfig.CACHE_MOVIE, key = "#id")
    public MovieResponse getById(Long id) {
        return MovieResponse.from(findMovieOrThrow(id));
    }

    @Transactional
    @Caching(evict = {
            @CacheEvict(cacheNames = RedisCacheConfig.CACHE_MOVIES, allEntries = true),
            @CacheEvict(cacheNames = RedisCacheConfig.CACHE_MOVIE, key = "#id"),
            @CacheEvict(cacheNames = RedisCacheConfig.CACHE_SHOWTIMES, allEntries = true),
            @CacheEvict(cacheNames = RedisCacheConfig.CACHE_SHOWTIME, allEntries = true)
    })
    public MovieResponse update(Long id, MovieRequest request) {
        Movie movie = findMovieOrThrow(id);
        applyRequest(movie, request);
        return MovieResponse.from(movieRepository.save(movie));
    }

    @Transactional
    @Caching(evict = {
            @CacheEvict(cacheNames = RedisCacheConfig.CACHE_MOVIES, allEntries = true),
            @CacheEvict(cacheNames = RedisCacheConfig.CACHE_MOVIE, key = "#id"),
            @CacheEvict(cacheNames = RedisCacheConfig.CACHE_SHOWTIMES, allEntries = true),
            @CacheEvict(cacheNames = RedisCacheConfig.CACHE_SHOWTIME, allEntries = true)
    })
    public void delete(Long id) {
        Movie movie = findMovieOrThrow(id);
        movieRepository.delete(movie);
    }

    private Movie findMovieOrThrow(Long id) {
        return movieRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Movie not found with id: " + id));
    }

    private void applyRequest(Movie movie, MovieRequest request) {
        movie.setTitle(request.title().trim());
        movie.setDurationMinutes(request.durationMinutes());
        movie.setGenre(request.genre().trim());
        movie.setReleaseDate(request.releaseDate());
        movie.setPosterUrl(normalizeOptionalUrl(request.posterUrl()));
        movie.setBackdropUrl(normalizeOptionalUrl(request.backdropUrl()));
    }

    private String normalizeOptionalUrl(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
