package com.cineflow.showtime.unit;

import com.cineflow.showtime.controller.MovieController;
import com.cineflow.showtime.dto.MovieRequest;
import com.cineflow.showtime.dto.MovieResponse;
import com.cineflow.showtime.exception.GlobalExceptionHandler;
import com.cineflow.showtime.service.MovieService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class MovieControllerTest {

    @Mock
    private MovieService movieService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        ObjectMapper objectMapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();

        mockMvc = MockMvcBuilders.standaloneSetup(new MovieController(movieService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(objectMapper))
                .setValidator(validator)
                .build();
    }

    @Test
    void shouldCreateMovieWithPosterAndBackdropUrls() throws Exception {
        MovieResponse response = new MovieResponse(
                10L,
                "Dune: Part Two",
                166,
                "Sci-Fi",
                LocalDate.of(2024, 3, 1),
                "https://image.tmdb.org/t/p/w500/poster.jpg",
                "https://image.tmdb.org/t/p/w1280/backdrop.jpg",
                OffsetDateTime.of(2026, 12, 20, 17, 0, 0, 0, ZoneOffset.ofHours(7))
        );
        when(movieService.create(any(MovieRequest.class))).thenReturn(response);

        String payload = """
                {
                  "title": "Dune: Part Two",
                  "durationMinutes": 166,
                  "genre": "Sci-Fi",
                  "releaseDate": "2024-03-01",
                  "posterUrl": "https://image.tmdb.org/t/p/w500/poster.jpg",
                  "backdropUrl": "https://image.tmdb.org/t/p/w1280/backdrop.jpg"
                }
                """;

        mockMvc.perform(post("/api/v1/movies")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(10))
                .andExpect(jsonPath("$.posterUrl").value("https://image.tmdb.org/t/p/w500/poster.jpg"))
                .andExpect(jsonPath("$.backdropUrl").value("https://image.tmdb.org/t/p/w1280/backdrop.jpg"));

        verify(movieService).create(new MovieRequest(
                "Dune: Part Two",
                166,
                "Sci-Fi",
                LocalDate.of(2024, 3, 1),
                "https://image.tmdb.org/t/p/w500/poster.jpg",
                "https://image.tmdb.org/t/p/w1280/backdrop.jpg"
        ));
    }

    @Test
    void shouldAcceptLegacyPayloadOmittingMediaUrls() throws Exception {
        MovieResponse response = new MovieResponse(
                11L,
                "Arrival",
                116,
                "Sci-Fi",
                LocalDate.of(2016, 11, 11),
                null,
                null,
                OffsetDateTime.of(2026, 12, 20, 17, 0, 0, 0, ZoneOffset.ofHours(7))
        );
        when(movieService.create(any(MovieRequest.class))).thenReturn(response);

        String payload = """
                {
                  "title": "Arrival",
                  "durationMinutes": 116,
                  "genre": "Sci-Fi",
                  "releaseDate": "2016-11-11"
                }
                """;

        mockMvc.perform(post("/api/v1/movies")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(11))
                .andExpect(jsonPath("$.posterUrl").isEmpty())
                .andExpect(jsonPath("$.backdropUrl").isEmpty());

        verify(movieService).create(new MovieRequest(
                "Arrival",
                116,
                "Sci-Fi",
                LocalDate.of(2016, 11, 11),
                null,
                null
        ));
    }

    @Test
    void shouldRejectPosterUrlExceeding1000Characters() throws Exception {
        String tooLongUrl = "https://example.com/" + "a".repeat(985);
        String payload = """
                {
                  "title": "Dune: Part Two",
                  "durationMinutes": 166,
                  "genre": "Sci-Fi",
                  "releaseDate": "2024-03-01",
                  "posterUrl": "%s"
                }
                """.formatted(tooLongUrl);

        mockMvc.perform(post("/api/v1/movies")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(movieService);
    }

    @Test
    void shouldRejectBackdropUrlExceeding1000CharactersOnUpdate() throws Exception {
        String tooLongUrl = "https://example.com/" + "b".repeat(985);
        String payload = """
                {
                  "title": "Dune: Part Two",
                  "durationMinutes": 166,
                  "genre": "Sci-Fi",
                  "releaseDate": "2024-03-01",
                  "backdropUrl": "%s"
                }
                """.formatted(tooLongUrl);

        mockMvc.perform(put("/api/v1/movies/{movieId}", 10L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(movieService);
    }

    @Test
    void shouldUpdateMovieWithMediaUrls() throws Exception {
        MovieResponse response = new MovieResponse(
                10L,
                "Dune: Part Two",
                166,
                "Sci-Fi",
                LocalDate.of(2024, 3, 1),
                "https://image.tmdb.org/t/p/w500/updated-poster.jpg",
                "https://image.tmdb.org/t/p/w1280/updated-backdrop.jpg",
                OffsetDateTime.of(2026, 12, 20, 17, 0, 0, 0, ZoneOffset.ofHours(7))
        );
        when(movieService.update(eq(10L), any(MovieRequest.class))).thenReturn(response);

        String payload = """
                {
                  "title": "Dune: Part Two",
                  "durationMinutes": 166,
                  "genre": "Sci-Fi",
                  "releaseDate": "2024-03-01",
                  "posterUrl": "https://image.tmdb.org/t/p/w500/updated-poster.jpg",
                  "backdropUrl": "https://image.tmdb.org/t/p/w1280/updated-backdrop.jpg"
                }
                """;

        mockMvc.perform(put("/api/v1/movies/{movieId}", 10L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.posterUrl").value("https://image.tmdb.org/t/p/w500/updated-poster.jpg"))
                .andExpect(jsonPath("$.backdropUrl").value("https://image.tmdb.org/t/p/w1280/updated-backdrop.jpg"));
    }
}
