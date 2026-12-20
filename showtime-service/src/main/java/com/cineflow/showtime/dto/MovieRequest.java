package com.cineflow.showtime.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

public record MovieRequest(
        @NotBlank(message = "Movie title must not be blank")
        String title,

        @NotNull(message = "Duration is required")
        @Positive(message = "Duration must be positive")
        Integer durationMinutes,

        @NotBlank(message = "Genre must not be blank")
        String genre,

        @NotNull(message = "Release date is required")
        LocalDate releaseDate,

        @Size(max = 1000, message = "Poster URL must not exceed 1000 characters")
        String posterUrl,

        @Size(max = 1000, message = "Backdrop URL must not exceed 1000 characters")
        String backdropUrl
) {
    public MovieRequest(String title, Integer durationMinutes, String genre, LocalDate releaseDate) {
        this(title, durationMinutes, genre, releaseDate, null, null);
    }
}
