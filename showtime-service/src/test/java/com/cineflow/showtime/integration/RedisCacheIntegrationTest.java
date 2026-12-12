package com.cineflow.showtime.integration;

import com.cineflow.showtime.dto.MovieRequest;
import com.cineflow.showtime.dto.MovieResponse;
import com.cineflow.showtime.dto.ScreenRoomRequest;
import com.cineflow.showtime.dto.ScreenRoomResponse;
import com.cineflow.showtime.dto.ShowtimeRequest;
import com.cineflow.showtime.dto.ShowtimeResponse;
import com.cineflow.showtime.dto.ShowtimeSeatResponse;
import com.cineflow.showtime.dto.TheaterRequest;
import com.cineflow.showtime.dto.TheaterResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class RedisCacheIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @Test
    void shouldCacheMoviesInRedisAndEvictOnUpdate() {
        MovieResponse created = restTemplate.postForObject(
                "/api/v1/movies",
                new MovieRequest("Conan Movie 28", 110, "Mystery", LocalDate.of(2026, 7, 1)),
                MovieResponse.class
        );
        assertThat(created).isNotNull();

        String moviesListKey = "showtime:movies::all";
        String movieByIdKey = "showtime:movie::" + created.id();

        // 1. First GET populates Redis cache
        ResponseEntity<List<MovieResponse>> listResponse = restTemplate.exchange(
                "/api/v1/movies",
                HttpMethod.GET,
                null,
                new ParameterizedTypeReference<>() {}
        );
        assertThat(listResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(redisTemplate.hasKey(moviesListKey)).isTrue();

        MovieResponse fetched = restTemplate.getForObject("/api/v1/movies/{id}", MovieResponse.class, created.id());
        assertThat(fetched).isNotNull();
        assertThat(redisTemplate.hasKey(movieByIdKey)).isTrue();

        // 2. Second GET hits Redis cache and deserializes Java record cleanly
        MovieResponse cachedHit = restTemplate.getForObject("/api/v1/movies/{id}", MovieResponse.class, created.id());
        assertThat(cachedHit).isNotNull();
        assertThat(cachedHit.title()).isEqualTo("Conan Movie 28");
        assertThat(cachedHit.createdAt().getOffset()).isEqualTo(ZoneOffset.ofHours(7));

        // 3. PUT update evicts both caches
        restTemplate.exchange(
                "/api/v1/movies/{id}",
                HttpMethod.PUT,
                new HttpEntity<>(new MovieRequest("Conan Movie 28 (IMAX)", 115, "Mystery", LocalDate.of(2026, 7, 1))),
                MovieResponse.class,
                created.id()
        );
        assertThat(redisTemplate.hasKey(moviesListKey)).isFalse();
        assertThat(redisTemplate.hasKey(movieByIdKey)).isFalse();

        MovieResponse afterUpdate = restTemplate.getForObject("/api/v1/movies/{id}", MovieResponse.class, created.id());
        assertThat(afterUpdate).isNotNull();
        assertThat(afterUpdate.title()).isEqualTo("Conan Movie 28 (IMAX)");
    }

    @Test
    void shouldCacheShowtimeMetadataAndNeverCacheSeatAvailability() {
        MovieResponse movie = restTemplate.postForObject(
                "/api/v1/movies",
                new MovieRequest("Spirited Away", 125, "Fantasy", LocalDate.of(2026, 8, 1)),
                MovieResponse.class
        );
        TheaterResponse theater = restTemplate.postForObject(
                "/api/v1/theaters",
                new TheaterRequest("CineFlow Cache Theater", "District 3, HCMC"),
                TheaterResponse.class
        );
        ScreenRoomResponse room = restTemplate.postForObject(
                "/api/v1/theaters/{theaterId}/rooms",
                new ScreenRoomRequest("Cache Room 01"),
                ScreenRoomResponse.class,
                theater.id()
        );
        ShowtimeResponse showtime = restTemplate.postForObject(
                "/api/v1/showtimes",
                new ShowtimeRequest(
                        movie.id(),
                        room.id(),
                        OffsetDateTime.of(2026, 12, 25, 19, 0, 0, 0, ZoneOffset.ofHours(7)),
                        new BigDecimal("95000.00")
                ),
                ShowtimeResponse.class
        );
        assertThat(showtime).isNotNull();

        String showtimesByMovieKey = "showtime:showtimes::movie:" + movie.id();
        String showtimeByIdKey = "showtime:showtime::" + showtime.id();

        // Populate showtime caches
        ResponseEntity<List<ShowtimeResponse>> firstListCall = restTemplate.exchange(
                "/api/v1/showtimes?movieId=" + movie.id(),
                HttpMethod.GET,
                null,
                new ParameterizedTypeReference<>() {}
        );
        assertThat(firstListCall.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(redisTemplate.hasKey(showtimesByMovieKey)).isTrue();

        // Second call hits Redis cache and preserves +07:00 offset and endTime
        ResponseEntity<List<ShowtimeResponse>> cachedListCall = restTemplate.exchange(
                "/api/v1/showtimes?movieId=" + movie.id(),
                HttpMethod.GET,
                null,
                new ParameterizedTypeReference<>() {}
        );
        assertThat(cachedListCall.getBody()).hasSize(1);
        assertThat(cachedListCall.getBody().getFirst().startTime().getOffset()).isEqualTo(ZoneOffset.ofHours(7));
        assertThat(cachedListCall.getBody().getFirst().endTime())
                .isEqualTo(cachedListCall.getBody().getFirst().startTime().plusMinutes(125));

        restTemplate.getForObject("/api/v1/showtimes/{id}", ShowtimeResponse.class, showtime.id());
        assertThat(redisTemplate.hasKey(showtimeByIdKey)).isTrue();

        // Seat availability endpoint must NEVER be cached in Redis
        ResponseEntity<List<ShowtimeSeatResponse>> seatsResponse = restTemplate.exchange(
                "/api/v1/showtimes/{id}/seats",
                HttpMethod.GET,
                null,
                new ParameterizedTypeReference<>() {},
                showtime.id()
        );
        assertThat(seatsResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(seatsResponse.getBody()).hasSize(50);

        Set<String> allKeys = redisTemplate.keys("*");
        assertThat(allKeys).isNotNull();
        assertThat(allKeys).noneMatch(key -> key.toLowerCase().contains("seat"));
    }
}
