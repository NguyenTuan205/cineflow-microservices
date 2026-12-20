package com.cineflow.showtime.unit;

import com.cineflow.showtime.dto.MovieRequest;
import com.cineflow.showtime.dto.MovieResponse;
import com.cineflow.showtime.entity.Movie;
import com.cineflow.showtime.repository.MovieRepository;
import com.cineflow.showtime.service.MovieService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MovieServiceTest {

    @Mock
    private MovieRepository movieRepository;

    @InjectMocks
    private MovieService movieService;

    @Captor
    private ArgumentCaptor<Movie> movieCaptor;

    @Test
    void shouldPersistAndReturnTrimmedMediaUrlsWhenCreatingMovie() {
        when(movieRepository.save(any(Movie.class))).thenAnswer(inv -> {
            Movie saved = inv.getArgument(0);
            saved.setId(1L);
            saved.setCreatedAt(Instant.parse("2026-12-20T10:00:00Z"));
            return saved;
        });

        MovieRequest request = new MovieRequest(
                "  Dune: Part Two  ",
                166,
                " Sci-Fi ",
                LocalDate.of(2024, 3, 1),
                "  https://image.tmdb.org/t/p/w500/poster.jpg  ",
                "  https://image.tmdb.org/t/p/w1280/backdrop.jpg  "
        );

        MovieResponse response = movieService.create(request);

        verify(movieRepository).save(movieCaptor.capture());
        Movie persisted = movieCaptor.getValue();
        assertThat(persisted.getTitle()).isEqualTo("Dune: Part Two");
        assertThat(persisted.getGenre()).isEqualTo("Sci-Fi");
        assertThat(persisted.getPosterUrl()).isEqualTo("https://image.tmdb.org/t/p/w500/poster.jpg");
        assertThat(persisted.getBackdropUrl()).isEqualTo("https://image.tmdb.org/t/p/w1280/backdrop.jpg");

        assertThat(response.posterUrl()).isEqualTo("https://image.tmdb.org/t/p/w500/poster.jpg");
        assertThat(response.backdropUrl()).isEqualTo("https://image.tmdb.org/t/p/w1280/backdrop.jpg");
    }

    @Test
    void shouldNormalizeBlankMediaUrlsToNullOnCreate() {
        when(movieRepository.save(any(Movie.class))).thenAnswer(inv -> {
            Movie saved = inv.getArgument(0);
            saved.setId(2L);
            saved.setCreatedAt(Instant.parse("2026-12-20T10:00:00Z"));
            return saved;
        });

        MovieRequest request = new MovieRequest(
                "Interstellar",
                169,
                "Sci-Fi",
                LocalDate.of(2014, 11, 7),
                "   ",
                ""
        );

        MovieResponse response = movieService.create(request);

        verify(movieRepository).save(movieCaptor.capture());
        assertThat(movieCaptor.getValue().getPosterUrl()).isNull();
        assertThat(movieCaptor.getValue().getBackdropUrl()).isNull();
        assertThat(response.posterUrl()).isNull();
        assertThat(response.backdropUrl()).isNull();
    }

    @Test
    void shouldRemainBackwardCompatibleWhenMediaUrlsAreOmitted() {
        when(movieRepository.save(any(Movie.class))).thenAnswer(inv -> {
            Movie saved = inv.getArgument(0);
            saved.setId(3L);
            saved.setCreatedAt(Instant.parse("2026-12-20T10:00:00Z"));
            return saved;
        });

        MovieRequest legacyRequest = new MovieRequest(
                "Arrival",
                116,
                "Sci-Fi",
                LocalDate.of(2016, 11, 11)
        );

        MovieResponse response = movieService.create(legacyRequest);

        assertThat(response.id()).isEqualTo(3L);
        assertThat(response.posterUrl()).isNull();
        assertThat(response.backdropUrl()).isNull();
    }

    @Test
    void shouldUpdateAndReadMediaUrls() {
        Movie existing = Movie.builder()
                .id(4L)
                .title("Parasite")
                .durationMinutes(132)
                .genre("Thriller")
                .releaseDate(LocalDate.of(2019, 5, 30))
                .createdAt(Instant.parse("2026-12-20T10:00:00Z"))
                .build();

        when(movieRepository.findById(4L)).thenReturn(Optional.of(existing));
        when(movieRepository.save(any(Movie.class))).thenAnswer(inv -> inv.getArgument(0));
        when(movieRepository.findAll()).thenReturn(List.of(existing));

        MovieRequest updateRequest = new MovieRequest(
                "Parasite",
                132,
                "Thriller",
                LocalDate.of(2019, 5, 30),
                "https://image.tmdb.org/t/p/w500/parasite.jpg",
                "   "
        );

        MovieResponse updated = movieService.update(4L, updateRequest);
        assertThat(updated.posterUrl()).isEqualTo("https://image.tmdb.org/t/p/w500/parasite.jpg");
        assertThat(updated.backdropUrl()).isNull();

        MovieResponse fetched = movieService.getById(4L);
        assertThat(fetched.posterUrl()).isEqualTo("https://image.tmdb.org/t/p/w500/parasite.jpg");
        assertThat(fetched.backdropUrl()).isNull();

        List<MovieResponse> all = movieService.getAll();
        assertThat(all).hasSize(1);
        assertThat(all.getFirst().posterUrl()).isEqualTo("https://image.tmdb.org/t/p/w500/parasite.jpg");
    }
}
