package com.cineflow.showtime.dto;

import com.cineflow.showtime.config.TimeZoneConfig;
import com.cineflow.showtime.entity.Movie;

import java.time.LocalDate;
import java.time.OffsetDateTime;

public record MovieResponse(
        Long id,
        String title,
        Integer durationMinutes,
        String genre,
        LocalDate releaseDate,
        String posterUrl,
        String backdropUrl,
        OffsetDateTime createdAt
) {
    public static MovieResponse from(Movie movie) {
        return new MovieResponse(
                movie.getId(),
                movie.getTitle(),
                movie.getDurationMinutes(),
                movie.getGenre(),
                movie.getReleaseDate(),
                movie.getPosterUrl(),
                movie.getBackdropUrl(),
                TimeZoneConfig.toVietnamTime(movie.getCreatedAt())
        );
    }
}
