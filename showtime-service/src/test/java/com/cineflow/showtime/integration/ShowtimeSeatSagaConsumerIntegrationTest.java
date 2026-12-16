package com.cineflow.showtime.integration;

import com.cineflow.common.event.BookingCancelledEvent;
import com.cineflow.common.event.BookingConfirmedEvent;
import com.cineflow.common.event.BookingExpiredEvent;
import com.cineflow.common.event.SagaTopics;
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
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.kafka.core.KafkaTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;

class ShowtimeSeatSagaConsumerIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private ShowtimeSeatRepository showtimeSeatRepository;

    @Autowired
    private KafkaTemplate<String, String> kafkaTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void shouldConfirmHeldSeatsToBookedAndHandleDuplicatesAndMalformedMessages() throws Exception {
        ShowtimeResponse showtime = createSampleShowtime("Dune Saga", 155, "Saga Room 1");
        List<ShowtimeSeatResponse> seats = fetchSeats(showtime.id());
        ShowtimeSeatResponse a1 = seats.get(0);
        ShowtimeSeatResponse a2 = seats.get(1);
        ShowtimeSeatResponse a3 = seats.get(2);

        UUID bookingId = UUID.randomUUID();
        holdSeats(showtime.id(), bookingId, 10L, List.of(a1.seatId(), a2.seatId()), OffsetDateTime.now(ZoneOffset.ofHours(7)).plusMinutes(10));

        BookingConfirmedEvent confirmed = new BookingConfirmedEvent(
                UUID.randomUUID(),
                bookingId,
                showtime.id(),
                10L,
                List.of(a1.id(), a2.id()),
                List.of(a1.seatCode(), a2.seatCode()),
                new BigDecimal("190000.00"),
                Instant.now()
        );
        send(SagaTopics.BOOKING_CONFIRMED, bookingId.toString(), objectMapper.writeValueAsString(confirmed));

        awaitUntil(() -> isSeatStatus(a1.id(), SeatStatus.BOOKED)
                && isSeatStatus(a2.id(), SeatStatus.BOOKED), 10_000L);

        // Duplicate confirmed + malformed JSON + "null" followed by sentinel confirmed
        send(SagaTopics.BOOKING_CONFIRMED, bookingId.toString(), objectMapper.writeValueAsString(confirmed));
        send(SagaTopics.BOOKING_CONFIRMED, bookingId.toString(), "{not-json");
        send(SagaTopics.BOOKING_CONFIRMED, bookingId.toString(), "null");

        UUID sentinelBookingId = UUID.randomUUID();
        holdSeats(showtime.id(), sentinelBookingId, 11L, List.of(a3.seatId()), OffsetDateTime.now(ZoneOffset.ofHours(7)).plusMinutes(10));
        BookingConfirmedEvent sentinelEvent = new BookingConfirmedEvent(
                UUID.randomUUID(),
                sentinelBookingId,
                showtime.id(),
                11L,
                List.of(a3.id()),
                List.of(a3.seatCode()),
                new BigDecimal("95000.00"),
                Instant.now()
        );
        send(SagaTopics.BOOKING_CONFIRMED, sentinelBookingId.toString(), objectMapper.writeValueAsString(sentinelEvent));

        awaitUntil(() -> isSeatStatus(a3.id(), SeatStatus.BOOKED), 10_000L);

        ShowtimeSeat bookedA1 = showtimeSeatRepository.findById(a1.id()).orElseThrow();
        assertThat(bookedA1.getStatus()).isEqualTo(SeatStatus.BOOKED);
        assertThat(bookedA1.getLockExpiresAt()).isNull();
        assertThat(bookedA1.getLockedByBookingId()).isEqualTo(bookingId);
    }

    @Test
    void shouldReleaseHeldSeatsOnExpiredAndCancelledAndProtectAgainstStaleOwnerEvents() throws Exception {
        ShowtimeResponse showtime = createSampleShowtime("Avatar Saga", 180, "Saga Room 2");
        List<ShowtimeSeatResponse> seats = fetchSeats(showtime.id());
        ShowtimeSeatResponse b1 = seats.get(10);
        ShowtimeSeatResponse b2 = seats.get(11);
        ShowtimeSeatResponse c1 = seats.get(20);
        ShowtimeSeatResponse c2 = seats.get(21);
        ShowtimeSeatResponse c3 = seats.get(22);

        OffsetDateTime activeExpiry = OffsetDateTime.now(ZoneOffset.ofHours(7)).plusMinutes(10);

        // 1. Expired release
        UUID expiredBookingId = UUID.randomUUID();
        holdSeats(showtime.id(), expiredBookingId, 20L, List.of(b1.seatId()), activeExpiry);
        send(SagaTopics.BOOKING_EXPIRED, expiredBookingId.toString(), objectMapper.writeValueAsString(
                new BookingExpiredEvent(UUID.randomUUID(), expiredBookingId, showtime.id(), 20L, List.of(b1.id()), Instant.now())
        ));

        // 2. Cancelled release
        UUID cancelledBookingId = UUID.randomUUID();
        holdSeats(showtime.id(), cancelledBookingId, 21L, List.of(b2.seatId()), activeExpiry);
        send(SagaTopics.BOOKING_CANCELLED, cancelledBookingId.toString(), objectMapper.writeValueAsString(
                new BookingCancelledEvent(UUID.randomUUID(), cancelledBookingId, showtime.id(), 21L, List.of(b2.id()), "USER_CANCELLED", Instant.now())
        ));

        awaitUntil(() -> isSeatStatus(b1.id(), SeatStatus.AVAILABLE)
                && isSeatStatus(b2.id(), SeatStatus.AVAILABLE), 10_000L);

        ShowtimeSeat releasedB1 = showtimeSeatRepository.findById(b1.id()).orElseThrow();
        assertThat(releasedB1.getLockedByBookingId()).isNull();
        assertThat(releasedB1.getLockedByUserId()).isNull();
        assertThat(releasedB1.getLockExpiresAt()).isNull();

        ShowtimeSeat releasedB2 = showtimeSeatRepository.findById(b2.id()).orElseThrow();
        assertThat(releasedB2.getLockedByBookingId()).isNull();
        assertThat(releasedB2.getLockedByUserId()).isNull();
        assertThat(releasedB2.getLockExpiresAt()).isNull();

        // 3. ADR-0002 Ownership Guard: c1 taken over by newBookingId after oldBookingId expired
        UUID oldBookingId = UUID.randomUUID();
        UUID newBookingId = UUID.randomUUID();
        holdSeats(showtime.id(), oldBookingId, 30L, List.of(c1.seatId()), activeExpiry);
        ShowtimeSeat c1Entity = showtimeSeatRepository.findById(c1.id()).orElseThrow();
        c1Entity.setLockExpiresAt(Instant.now().minusSeconds(30));
        showtimeSeatRepository.saveAndFlush(c1Entity);
        holdSeats(showtime.id(), newBookingId, 31L, List.of(c1.seatId()), activeExpiry);

        // 4. Already BOOKED seat c2 must not be released by a stale cancelled event
        UUID bookedId = UUID.randomUUID();
        holdSeats(showtime.id(), bookedId, 32L, List.of(c2.seatId()), activeExpiry);
        send(SagaTopics.BOOKING_CONFIRMED, bookedId.toString(), objectMapper.writeValueAsString(
                new BookingConfirmedEvent(UUID.randomUUID(), bookedId, showtime.id(), 32L, List.of(c2.id()), List.of(c2.seatCode()), new BigDecimal("95000.00"), Instant.now())
        ));
        awaitUntil(() -> isSeatStatus(c2.id(), SeatStatus.BOOKED), 10_000L);

        // Send stale expired for oldBookingId (c1) and stale cancelled for bookedId (c2), plus sentinel expired for c3
        UUID sentinelExpiredId = UUID.randomUUID();
        holdSeats(showtime.id(), sentinelExpiredId, 33L, List.of(c3.seatId()), activeExpiry);

        send(SagaTopics.BOOKING_EXPIRED, oldBookingId.toString(), objectMapper.writeValueAsString(
                new BookingExpiredEvent(UUID.randomUUID(), oldBookingId, showtime.id(), 30L, List.of(c1.id()), Instant.now())
        ));
        send(SagaTopics.BOOKING_CANCELLED, bookedId.toString(), objectMapper.writeValueAsString(
                new BookingCancelledEvent(UUID.randomUUID(), bookedId, showtime.id(), 32L, List.of(c2.id()), "STALE_CANCEL", Instant.now())
        ));
        send(SagaTopics.BOOKING_EXPIRED, sentinelExpiredId.toString(), objectMapper.writeValueAsString(
                new BookingExpiredEvent(UUID.randomUUID(), sentinelExpiredId, showtime.id(), 33L, List.of(c3.id()), Instant.now())
        ));

        awaitUntil(() -> isSeatStatus(c3.id(), SeatStatus.AVAILABLE), 10_000L);

        ShowtimeSeat protectedC1 = showtimeSeatRepository.findById(c1.id()).orElseThrow();
        assertThat(protectedC1.getStatus()).isEqualTo(SeatStatus.LOCKED);
        assertThat(protectedC1.getLockedByBookingId()).isEqualTo(newBookingId);

        ShowtimeSeat protectedC2 = showtimeSeatRepository.findById(c2.id()).orElseThrow();
        assertThat(protectedC2.getStatus()).isEqualTo(SeatStatus.BOOKED);
    }

    private void holdSeats(Long showtimeId, UUID bookingId, Long userId, List<Long> seatIds, OffsetDateTime expiresAt) {
        ResponseEntity<HoldSeatsResponse> resp = restTemplate.postForEntity(
                "/internal/showtimes/{id}/seats/hold",
                new HoldSeatsRequest(bookingId, userId, seatIds, expiresAt),
                HoldSeatsResponse.class,
                showtimeId
        );
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    private ShowtimeResponse createSampleShowtime(String title, int duration, String roomName) {
        MovieResponse movie = restTemplate.postForObject(
                "/api/v1/movies",
                new MovieRequest(title, duration, "Sci-Fi", LocalDate.of(2026, 12, 1)),
                MovieResponse.class
        );
        TheaterResponse theater = restTemplate.postForObject(
                "/api/v1/theaters",
                new TheaterRequest("CineFlow " + roomName, "HCMC"),
                TheaterResponse.class
        );
        ScreenRoomResponse room = restTemplate.postForObject(
                "/api/v1/theaters/{theaterId}/rooms",
                new ScreenRoomRequest(roomName),
                ScreenRoomResponse.class,
                theater.id()
        );
        return restTemplate.postForObject(
                "/api/v1/showtimes",
                new ShowtimeRequest(movie.id(), room.id(), OffsetDateTime.of(2026, 12, 20, 19, 0, 0, 0, ZoneOffset.ofHours(7)), new BigDecimal("95000.00")),
                ShowtimeResponse.class
        );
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
        return response.getBody();
    }

    private boolean isSeatStatus(Long showtimeSeatId, SeatStatus expected) {
        return showtimeSeatRepository.findById(showtimeSeatId)
                .map(seat -> seat.getStatus() == expected)
                .orElse(false);
    }

    private void send(String topic, String key, String payload) throws Exception {
        kafkaTemplate.send(topic, key, payload).get(5, TimeUnit.SECONDS);
    }

    private void awaitUntil(BooleanSupplier condition, long timeoutMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(100);
        }
        assertThat(condition.getAsBoolean()).as("Condition not met within %d ms", timeoutMs).isTrue();
    }
}
