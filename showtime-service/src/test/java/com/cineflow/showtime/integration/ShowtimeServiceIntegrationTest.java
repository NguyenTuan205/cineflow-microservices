package com.cineflow.showtime.integration;

import com.cineflow.showtime.dto.HoldSeatsRequest;
import com.cineflow.showtime.dto.HoldSeatsResponse;
import com.cineflow.showtime.dto.MovieRequest;
import com.cineflow.showtime.dto.MovieResponse;
import com.cineflow.showtime.dto.ScreenRoomRequest;
import com.cineflow.showtime.dto.ScreenRoomResponse;
import com.cineflow.showtime.dto.ShowtimeRequest;
import com.cineflow.showtime.dto.ShowtimeResponse;
import com.cineflow.showtime.dto.ShowtimeSeatResponse;
import com.cineflow.showtime.dto.TheaterRequest;
import com.cineflow.showtime.dto.TheaterResponse;
import com.cineflow.showtime.entity.SeatStatus;
import com.cineflow.showtime.entity.ShowtimeSeat;
import com.cineflow.showtime.repository.ShowtimeSeatRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class ShowtimeServiceIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private ShowtimeSeatRepository showtimeSeatRepository;

    @Test
    void shouldCreateRoomAndShowtimeWith50AvailableSeatsAndVietnamEndTime() {
        ShowtimeResponse showtime = createSampleShowtime("Doraemon", 105, "Room 01", new BigDecimal("85000.00"));

        assertThat(showtime.endTime()).isEqualTo(showtime.startTime().plusMinutes(105));
        assertThat(showtime.startTime().getOffset()).isEqualTo(ZoneOffset.ofHours(7));

        List<ShowtimeSeatResponse> seats = fetchSeats(showtime.id());
        assertThat(seats).hasSize(50);
        assertThat(seats.getFirst().seatCode()).isEqualTo("A1");
        assertThat(seats.getLast().seatCode()).isEqualTo("E10");
        assertThat(seats).allSatisfy(seat -> assertThat(seat.status()).isEqualTo(SeatStatus.AVAILABLE));
    }

    @Test
    void shouldHoldSeatsAtomicallyAndRollbackWhenAnySeatIsUnavailable() {
        ShowtimeResponse showtime = createSampleShowtime("Interstellar", 169, "Room 02", new BigDecimal("95000.00"));
        List<ShowtimeSeatResponse> seats = fetchSeats(showtime.id());

        Long seatA1 = seats.get(0).seatId();
        Long seatA2 = seats.get(1).seatId();
        Long seatA3 = seats.get(2).seatId();

        UUID firstBookingId = UUID.randomUUID();
        OffsetDateTime expiresAt = OffsetDateTime.now(ZoneOffset.ofHours(7)).plusMinutes(10);

        ResponseEntity<HoldSeatsResponse> firstHold = restTemplate.postForEntity(
                "/internal/showtimes/{id}/seats/hold",
                new HoldSeatsRequest(firstBookingId, 100L, List.of(seatA1, seatA2), expiresAt),
                HoldSeatsResponse.class,
                showtime.id()
        );

        assertThat(firstHold.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(firstHold.getBody()).isNotNull();
        assertThat(firstHold.getBody().totalAmount()).isEqualByComparingTo("190000.00");
        assertThat(firstHold.getBody().seats()).hasSize(2);

        // Second booking tries to hold [A2, A3] -> must fail with 409 and keep A3 AVAILABLE
        ResponseEntity<String> conflictHold = restTemplate.postForEntity(
                "/internal/showtimes/{id}/seats/hold",
                new HoldSeatsRequest(UUID.randomUUID(), 200L, List.of(seatA2, seatA3), expiresAt),
                String.class,
                showtime.id()
        );

        assertThat(conflictHold.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        List<ShowtimeSeatResponse> refreshedSeats = fetchSeats(showtime.id());
        assertThat(refreshedSeats.get(0).status()).isEqualTo(SeatStatus.LOCKED);
        assertThat(refreshedSeats.get(1).status()).isEqualTo(SeatStatus.LOCKED);
        assertThat(refreshedSeats.get(2).status()).isEqualTo(SeatStatus.AVAILABLE);
    }

    @Test
    void shouldAllowOnlyOneWinnerUnder20ConcurrentHoldRequestsForSameSeat() throws Exception {
        ShowtimeResponse showtime = createSampleShowtime("Avengers", 150, "Room 03", new BigDecimal("100000.00"));
        List<ShowtimeSeatResponse> seats = fetchSeats(showtime.id());
        Long targetSeatId = seats.getFirst().seatId();

        int threadCount = 20;
        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        CountDownLatch readyLatch = new CountDownLatch(threadCount);
        CountDownLatch startLatch = new CountDownLatch(1);

        AtomicInteger successCount = new AtomicInteger();
        AtomicInteger conflictCount = new AtomicInteger();
        AtomicReference<UUID> winningBookingId = new AtomicReference<>();
        List<Future<?>> futures = new ArrayList<>();

        OffsetDateTime expiresAt = OffsetDateTime.now(ZoneOffset.ofHours(7)).plusMinutes(10);

        try {
            for (int i = 0; i < threadCount; i++) {
                final long userId = i + 1L;
                final UUID bookingId = UUID.randomUUID();
                futures.add(executor.submit(() -> {
                    readyLatch.countDown();
                    try {
                        startLatch.await();
                        ResponseEntity<String> response = restTemplate.postForEntity(
                                "/internal/showtimes/{id}/seats/hold",
                                new HoldSeatsRequest(bookingId, userId, List.of(targetSeatId), expiresAt),
                                String.class,
                                showtime.id()
                        );
                        if (response.getStatusCode() == HttpStatus.OK) {
                            successCount.incrementAndGet();
                            winningBookingId.set(bookingId);
                        } else if (response.getStatusCode() == HttpStatus.CONFLICT) {
                            conflictCount.incrementAndGet();
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }));
            }

            readyLatch.await();
            startLatch.countDown();

            for (Future<?> future : futures) {
                future.get();
            }
        } finally {
            executor.shutdownNow();
        }

        assertThat(successCount.get()).isEqualTo(1);
        assertThat(conflictCount.get()).isEqualTo(threadCount - 1);
        assertThat(winningBookingId.get()).isNotNull();

        ShowtimeSeat dbSeat = showtimeSeatRepository
                .findByShowtimeIdAndSeatIdIn(showtime.id(), List.of(targetSeatId))
                .getFirst();
        assertThat(dbSeat.getStatus()).isEqualTo(SeatStatus.LOCKED);
        assertThat(dbSeat.getLockedByBookingId()).isEqualTo(winningBookingId.get());
        assertThat(dbSeat.getVersion()).isEqualTo(1);
    }

    @Test
    void shouldProjectExpiredHoldAsAvailableAndAllowTakeoverWithVersionIncrement() {
        ShowtimeResponse showtime = createSampleShowtime("Dune", 155, "Room 04", new BigDecimal("110000.00"));
        List<ShowtimeSeatResponse> seats = fetchSeats(showtime.id());
        Long seatA1 = seats.get(0).seatId();
        Long seatA2 = seats.get(1).seatId();

        UUID originalBookingId = UUID.randomUUID();
        OffsetDateTime initialExpiry = OffsetDateTime.now(ZoneOffset.ofHours(7)).plusMinutes(10);

        ResponseEntity<HoldSeatsResponse> initialHold = restTemplate.postForEntity(
                "/internal/showtimes/{id}/seats/hold",
                new HoldSeatsRequest(originalBookingId, 100L, List.of(seatA1), initialExpiry),
                HoldSeatsResponse.class,
                showtime.id()
        );
        assertThat(initialHold.getStatusCode()).isEqualTo(HttpStatus.OK);

        // Simulate hold expiry on A1 and mark A2 as BOOKED
        ShowtimeSeat dbSeatA1 = showtimeSeatRepository.findByShowtimeIdAndSeatIdIn(showtime.id(), List.of(seatA1)).getFirst();
        dbSeatA1.setLockExpiresAt(Instant.now().minusSeconds(30));
        ShowtimeSeat expiredSeatA1 = showtimeSeatRepository.saveAndFlush(dbSeatA1);
        int versionBeforeTakeover = expiredSeatA1.getVersion();

        ShowtimeSeat dbSeatA2 = showtimeSeatRepository.findByShowtimeIdAndSeatIdIn(showtime.id(), List.of(seatA2)).getFirst();
        dbSeatA2.setStatus(SeatStatus.BOOKED);
        showtimeSeatRepository.saveAndFlush(dbSeatA2);

        // GET /seats should project expired A1 as AVAILABLE with null lockExpiresAt, and keep A2 BOOKED
        List<ShowtimeSeatResponse> projectedSeats = fetchSeats(showtime.id());
        assertThat(projectedSeats.get(0).status()).isEqualTo(SeatStatus.AVAILABLE);
        assertThat(projectedSeats.get(0).lockExpiresAt()).isNull();
        assertThat(projectedSeats.get(1).status()).isEqualTo(SeatStatus.BOOKED);

        // New booking can reclaim expired A1
        UUID takeoverBookingId = UUID.randomUUID();
        OffsetDateTime newExpiry = OffsetDateTime.now(ZoneOffset.ofHours(7)).plusMinutes(10);
        ResponseEntity<HoldSeatsResponse> takeoverHold = restTemplate.postForEntity(
                "/internal/showtimes/{id}/seats/hold",
                new HoldSeatsRequest(takeoverBookingId, 200L, List.of(seatA1), newExpiry),
                HoldSeatsResponse.class,
                showtime.id()
        );
        assertThat(takeoverHold.getStatusCode()).isEqualTo(HttpStatus.OK);

        ShowtimeSeat reclaimedSeatA1 = showtimeSeatRepository.findByShowtimeIdAndSeatIdIn(showtime.id(), List.of(seatA1)).getFirst();
        assertThat(reclaimedSeatA1.getStatus()).isEqualTo(SeatStatus.LOCKED);
        assertThat(reclaimedSeatA1.getLockedByBookingId()).isEqualTo(takeoverBookingId);
        assertThat(reclaimedSeatA1.getLockedByUserId()).isEqualTo(200L);
        assertThat(reclaimedSeatA1.getLockExpiresAt()).isCloseTo(newExpiry.toInstant(), within(1, ChronoUnit.MILLIS));
        assertThat(reclaimedSeatA1.getVersion()).isEqualTo(versionBeforeTakeover + 1);

        // Holding BOOKED seat A2 must still fail with 409 Conflict
        ResponseEntity<String> bookedConflict = restTemplate.postForEntity(
                "/internal/showtimes/{id}/seats/hold",
                new HoldSeatsRequest(UUID.randomUUID(), 300L, List.of(seatA2), newExpiry),
                String.class,
                showtime.id()
        );
        assertThat(bookedConflict.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    void shouldPersistUpdateAndValidateMovieMediaUrls() {
        MovieResponse legacyCreated = restTemplate.postForObject(
                "/api/v1/movies",
                new MovieRequest("Legacy Film", 120, "Drama", LocalDate.of(2024, 1, 15)),
                MovieResponse.class
        );
        assertThat(legacyCreated).isNotNull();
        assertThat(legacyCreated.posterUrl()).isNull();
        assertThat(legacyCreated.backdropUrl()).isNull();

        ResponseEntity<MovieResponse> updated = restTemplate.exchange(
                "/api/v1/movies/{id}",
                HttpMethod.PUT,
                new HttpEntity<>(new MovieRequest(
                        "Legacy Film",
                        120,
                        "Drama",
                        LocalDate.of(2024, 1, 15),
                        "  https://image.tmdb.org/t/p/w500/legacy-poster.jpg  ",
                        "https://image.tmdb.org/t/p/w1280/legacy-backdrop.jpg"
                )),
                MovieResponse.class,
                legacyCreated.id()
        );
        assertThat(updated.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(updated.getBody()).isNotNull();
        assertThat(updated.getBody().posterUrl()).isEqualTo("https://image.tmdb.org/t/p/w500/legacy-poster.jpg");
        assertThat(updated.getBody().backdropUrl()).isEqualTo("https://image.tmdb.org/t/p/w1280/legacy-backdrop.jpg");

        MovieResponse fetched = restTemplate.getForObject(
                "/api/v1/movies/{id}",
                MovieResponse.class,
                legacyCreated.id()
        );
        assertThat(fetched).isNotNull();
        assertThat(fetched.posterUrl()).isEqualTo("https://image.tmdb.org/t/p/w500/legacy-poster.jpg");
        assertThat(fetched.backdropUrl()).isEqualTo("https://image.tmdb.org/t/p/w1280/legacy-backdrop.jpg");

        String tooLongUrl = "https://example.com/" + "x".repeat(985);
        ResponseEntity<String> invalid = restTemplate.postForEntity(
                "/api/v1/movies",
                new MovieRequest("Too Long", 100, "Drama", LocalDate.of(2024, 1, 15), tooLongUrl, null),
                String.class
        );
        assertThat(invalid.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    private ShowtimeResponse createSampleShowtime(String title, int duration, String roomName, BigDecimal basePrice) {
        MovieResponse movie = restTemplate.postForObject(
                "/api/v1/movies",
                new MovieRequest(title, duration, "Animation", LocalDate.of(2026, 12, 1)),
                MovieResponse.class
        );
        assertThat(movie).isNotNull();

        TheaterResponse theater = restTemplate.postForObject(
                "/api/v1/theaters",
                new TheaterRequest("CineFlow " + roomName, "District 1, HCMC"),
                TheaterResponse.class
        );
        assertThat(theater).isNotNull();

        ScreenRoomResponse room = restTemplate.postForObject(
                "/api/v1/theaters/{theaterId}/rooms",
                new ScreenRoomRequest(roomName),
                ScreenRoomResponse.class,
                theater.id()
        );
        assertThat(room).isNotNull();
        assertThat(room.totalSeats()).isEqualTo(50);

        OffsetDateTime startTime = OffsetDateTime.of(2026, 12, 20, 17, 30, 0, 0, ZoneOffset.ofHours(7));
        ShowtimeResponse showtime = restTemplate.postForObject(
                "/api/v1/showtimes",
                new ShowtimeRequest(movie.id(), room.id(), startTime, basePrice),
                ShowtimeResponse.class
        );
        assertThat(showtime).isNotNull();
        return showtime;
    }

    private List<ShowtimeSeatResponse> fetchSeats(Long showtimeId) {
        ResponseEntity<List<ShowtimeSeatResponse>> response = restTemplate.exchange(
                "/api/v1/showtimes/{id}/seats",
                HttpMethod.GET,
                null,
                new ParameterizedTypeReference<>() {},
                showtimeId
        );
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        return response.getBody();
    }
}
