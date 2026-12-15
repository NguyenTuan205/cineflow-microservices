package com.cineflow.booking.integration;

import com.cineflow.booking.dto.BookingResponse;
import com.cineflow.booking.dto.CreateBookingRequest;
import com.cineflow.booking.dto.HoldSeatsRequest;
import com.cineflow.booking.dto.HoldSeatsResponse;
import com.cineflow.booking.entity.Booking;
import com.cineflow.booking.entity.BookingItem;
import com.cineflow.booking.entity.BookingStatus;
import com.cineflow.booking.repository.BookingRepository;
import com.cineflow.common.error.ApiError;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class BookingAntiHoardingIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private BookingRepository bookingRepository;

    @Autowired
    private CircuitBreaker showtimeHoldCircuitBreaker;

    @Autowired
    private ObjectMapper objectMapper;

    @BeforeEach
    void resetState() {
        bookingRepository.deleteAll();
        showtimeHoldCircuitBreaker.reset();
        SHOWTIME_REQUEST_COUNT.set(0);
        stubSuccessfulShowtimeHold();
    }

    @Test
    void shouldRejectWith429DuringCooldownWithoutCallingShowtime() {
        saveExpiredBooking(42L, 10L, Instant.now().minusSeconds(60));

        ResponseEntity<ApiError> response = postBooking("42", new CreateBookingRequest(10L, List.of(1L)), ApiError.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().status()).isEqualTo(429);
        assertThat(SHOWTIME_REQUEST_COUNT.get()).isZero();
    }

    @Test
    void shouldAllowBookingAfterCooldownElapsesWhenBelowMaxExpiredLimit() {
        saveExpiredBooking(42L, 10L, Instant.now().minusSeconds(360));
        saveExpiredBooking(42L, 10L, Instant.now().minusSeconds(900));

        ResponseEntity<BookingResponse> response = postBooking("42", new CreateBookingRequest(10L, List.of(1L)), BookingResponse.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().status()).isEqualTo(BookingStatus.PENDING);
        assertThat(SHOWTIME_REQUEST_COUNT.get()).isEqualTo(1);
    }

    @Test
    void shouldAllowBookingDifferentShowtimeWhileInCooldownForAnotherShowtime() {
        saveExpiredBooking(42L, 10L, Instant.now().minusSeconds(30));

        ResponseEntity<BookingResponse> response = postBooking("42", new CreateBookingRequest(20L, List.of(1L)), BookingResponse.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().showtimeId()).isEqualTo(20L);
        assertThat(SHOWTIME_REQUEST_COUNT.get()).isEqualTo(1);
    }

    @Test
    void shouldRejectWith429WhenMaxExpiredLimitReachedEvenAfterCooldownPassed() {
        saveExpiredBooking(42L, 10L, Instant.now().minusSeconds(3600));
        saveExpiredBooking(42L, 10L, Instant.now().minusSeconds(2400));
        saveExpiredBooking(42L, 10L, Instant.now().minusSeconds(1200));

        ResponseEntity<ApiError> response = postBooking("42", new CreateBookingRequest(10L, List.of(1L)), ApiError.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().status()).isEqualTo(429);
        assertThat(SHOWTIME_REQUEST_COUNT.get()).isZero();
    }

    private void stubSuccessfulShowtimeHold() {
        SHOWTIME_STUB_HANDLER.set(stubRequest -> {
            try {
                HoldSeatsRequest holdRequest = objectMapper.readValue(stubRequest.body(), HoldSeatsRequest.class);
                Long seatId = holdRequest.seatIds().getFirst();
                HoldSeatsResponse response = new HoldSeatsResponse(
                        10L,
                        holdRequest.bookingId(),
                        holdRequest.lockExpiresAt(),
                        new BigDecimal("90000.00"),
                        List.of(new HoldSeatsResponse.HeldSeatItem(101L, seatId, "A" + seatId, new BigDecimal("90000.00")))
                );
                return new StubResponse(200, objectMapper.writeValueAsString(response));
            } catch (Exception ex) {
                throw new RuntimeException(ex);
            }
        });
    }

    private void saveExpiredBooking(Long userId, Long showtimeId, Instant expiresAt) {
        Booking booking = Booking.builder()
                .id(UUID.randomUUID())
                .userId(userId)
                .showtimeId(showtimeId)
                .totalAmount(new BigDecimal("90000.00"))
                .status(BookingStatus.EXPIRED)
                .expiresAt(expiresAt)
                .build();
        booking.addItem(BookingItem.builder()
                .showtimeSeatId(101L)
                .seatCode("A1")
                .price(new BigDecimal("90000.00"))
                .build());
        bookingRepository.saveAndFlush(booking);
    }

    private <T> ResponseEntity<T> postBooking(String userIdHeader, CreateBookingRequest request, Class<T> responseType) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-User-Id", userIdHeader);
        return restTemplate.postForEntity("/api/v1/bookings", new HttpEntity<>(request, headers), responseType);
    }
}
