package com.cineflow.booking.integration;

import com.cineflow.booking.dto.BookingResponse;
import com.cineflow.booking.dto.CreateBookingRequest;
import com.cineflow.booking.dto.HoldSeatsRequest;
import com.cineflow.booking.dto.HoldSeatsResponse;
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
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class BookingCreationIntegrationTest extends AbstractIntegrationTest {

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
        SHOWTIME_STUB_HANDLER.set(null);
    }

    @Test
    void shouldCreatePendingBookingsWithSortedSeatIdsAndVietnamTimestamps() {
        AtomicReference<HoldSeatsRequest> capturedRequest = new AtomicReference<>();
        SHOWTIME_STUB_HANDLER.set(stubRequest -> {
            try {
                HoldSeatsRequest holdRequest = objectMapper.readValue(stubRequest.body(), HoldSeatsRequest.class);
                capturedRequest.set(holdRequest);
                HoldSeatsResponse response = new HoldSeatsResponse(
                        10L,
                        holdRequest.bookingId(),
                        holdRequest.lockExpiresAt(),
                        new BigDecimal("180000.00"),
                        List.of(
                                new HoldSeatsResponse.HeldSeatItem(101L, 2L, "A2", new BigDecimal("90000.00")),
                                new HoldSeatsResponse.HeldSeatItem(102L, 5L, "A5", new BigDecimal("90000.00"))
                        )
                );
                return new StubResponse(200, objectMapper.writeValueAsString(response));
            } catch (Exception ex) {
                throw new RuntimeException(ex);
            }
        });

        ResponseEntity<BookingResponse> firstResponse = postBooking("42", new CreateBookingRequest(10L, List.of(5L, 2L)), BookingResponse.class);

        assertThat(firstResponse.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        BookingResponse body = firstResponse.getBody();
        assertThat(body).isNotNull();
        assertThat(body.bookingId()).isNotNull();
        assertThat(body.showtimeId()).isEqualTo(10L);
        assertThat(body.userId()).isEqualTo(42L);
        assertThat(body.status()).isEqualTo(BookingStatus.PENDING);
        assertThat(body.totalAmount()).isEqualByComparingTo("180000.00");
        assertThat(body.expiresAt().getOffset()).isEqualTo(ZoneOffset.ofHours(7));
        assertThat(body.createdAt().getOffset()).isEqualTo(ZoneOffset.ofHours(7));
        assertThat(body.items()).hasSize(2);
        assertThat(body.items().get(0).seatCode()).isEqualTo("A2");
        assertThat(body.items().get(1).seatCode()).isEqualTo("A5");

        assertThat(capturedRequest.get()).isNotNull();
        assertThat(capturedRequest.get().seatIds()).containsExactly(2L, 5L);
        assertThat(capturedRequest.get().bookingId()).isEqualTo(body.bookingId());

        // Same user can hold a second concurrent PENDING booking
        ResponseEntity<BookingResponse> secondResponse = postBooking("42", new CreateBookingRequest(10L, List.of(6L)), BookingResponse.class);
        assertThat(secondResponse.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(bookingRepository.count()).isEqualTo(2);
    }

    @Test
    void shouldReturn400WhenUserIdHeaderIsMissingOrInvalid() {
        CreateBookingRequest request = new CreateBookingRequest(10L, List.of(1L));

        ResponseEntity<ApiError> missingHeader = restTemplate.postForEntity("/api/v1/bookings", request, ApiError.class);
        assertThat(missingHeader.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(missingHeader.getBody()).isNotNull();
        assertThat(missingHeader.getBody().status()).isEqualTo(400);

        ResponseEntity<ApiError> nonNumericHeader = postBooking("abc", request, ApiError.class);
        assertThat(nonNumericHeader.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        ResponseEntity<ApiError> nonPositiveHeader = postBooking("0", request, ApiError.class);
        assertThat(nonPositiveHeader.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        assertThat(SHOWTIME_REQUEST_COUNT.get()).isZero();
    }

    @Test
    void shouldReturn400WhenShowtimeIdIsNullOrSeatsAreInvalidOrDuplicated() {
        ResponseEntity<ApiError> nullShowtimeId = postBooking("42", new CreateBookingRequest(null, List.of(1L)), ApiError.class);
        assertThat(nullShowtimeId.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        ResponseEntity<ApiError> emptySeats = postBooking("42", new CreateBookingRequest(10L, List.of()), ApiError.class);
        assertThat(emptySeats.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        ResponseEntity<ApiError> tooManySeats = postBooking(
                "42",
                new CreateBookingRequest(10L, List.of(1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L)),
                ApiError.class
        );
        assertThat(tooManySeats.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        ResponseEntity<ApiError> duplicateSeats = postBooking(
                "42",
                new CreateBookingRequest(10L, List.of(3L, 3L, 4L)),
                ApiError.class
        );
        assertThat(duplicateSeats.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(duplicateSeats.getBody()).isNotNull();
        assertThat(duplicateSeats.getBody().message()).containsIgnoringCase("duplicate");
        assertThat(SHOWTIME_REQUEST_COUNT.get()).isZero();
    }

    @Test
    void shouldPassThroughShowtime4xxErrorsWithoutTrippingCircuitBreaker() {
        SHOWTIME_STUB_HANDLER.set(req -> new StubResponse(
                409,
                "{\"status\":409,\"error\":\"Conflict\",\"message\":\"Seats are no longer available: A1\",\"path\":\"/internal/showtimes/10/seats/hold\"}"
        ));

        // 12 consecutive 409 responses exceed slidingWindowSize (10) and must NOT open the circuit
        for (int i = 0; i < 12; i++) {
            ResponseEntity<ApiError> conflict = postBooking("42", new CreateBookingRequest(10L, List.of(1L)), ApiError.class);
            assertThat(conflict.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
            assertThat(conflict.getBody()).isNotNull();
            assertThat(conflict.getBody().message()).contains("A1");
        }
        assertThat(showtimeHoldCircuitBreaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);

        SHOWTIME_STUB_HANDLER.set(req -> new StubResponse(
                404,
                "{\"status\":404,\"error\":\"Not Found\",\"message\":\"Showtime not found with id: 999\",\"path\":\"/internal/showtimes/999/seats/hold\"}"
        ));
        ResponseEntity<ApiError> notFound = postBooking("42", new CreateBookingRequest(999L, List.of(1L)), ApiError.class);
        assertThat(notFound.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        SHOWTIME_STUB_HANDLER.set(req -> new StubResponse(
                400,
                "{\"status\":400,\"error\":\"Bad Request\",\"message\":\"Invalid hold request\",\"path\":\"/internal/showtimes/10/seats/hold\"}"
        ));
        ResponseEntity<ApiError> badRequest = postBooking("42", new CreateBookingRequest(10L, List.of(1L)), ApiError.class);
        assertThat(badRequest.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        assertThat(showtimeHoldCircuitBreaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    void shouldReturn503AndOpenCircuitBreakerOnShowtime5xxFailures() {
        SHOWTIME_STUB_HANDLER.set(req -> new StubResponse(
                500,
                "{\"status\":500,\"error\":\"Internal Server Error\",\"message\":\"Database down\"}"
        ));

        for (int i = 0; i < 10; i++) {
            ResponseEntity<ApiError> response = postBooking("42", new CreateBookingRequest(10L, List.of(1L)), ApiError.class);
            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        }

        assertThat(showtimeHoldCircuitBreaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
        int countWhenOpened = SHOWTIME_REQUEST_COUNT.get();

        // Next call must fail fast with 503 without hitting Showtime stub
        ResponseEntity<ApiError> shortCircuited = postBooking("42", new CreateBookingRequest(10L, List.of(1L)), ApiError.class);
        assertThat(shortCircuited.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(SHOWTIME_REQUEST_COUNT.get()).isEqualTo(countWhenOpened);
    }

    @Test
    void shouldReturn503WhenShowtimeTimesOutWithoutRetrying() {
        SHOWTIME_STUB_HANDLER.set(req -> {
            try {
                Thread.sleep(2500);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
            return new StubResponse(200, "{}");
        });

        ResponseEntity<ApiError> response = postBooking("42", new CreateBookingRequest(10L, List.of(1L)), ApiError.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(SHOWTIME_REQUEST_COUNT.get()).isEqualTo(1);
    }

    @Test
    void shouldRollbackBookingPersistenceAtomicallyWhenItemInsertFails() {
        SHOWTIME_STUB_HANDLER.set(stubRequest -> {
            try {
                HoldSeatsRequest holdRequest = objectMapper.readValue(stubRequest.body(), HoldSeatsRequest.class);
                HoldSeatsResponse response = new HoldSeatsResponse(
                        10L,
                        holdRequest.bookingId(),
                        holdRequest.lockExpiresAt(),
                        new BigDecimal("90000.00"),
                        List.of(new HoldSeatsResponse.HeldSeatItem(101L, 1L, null, new BigDecimal("90000.00")))
                );
                return new StubResponse(200, objectMapper.writeValueAsString(response));
            } catch (Exception ex) {
                throw new RuntimeException(ex);
            }
        });

        ResponseEntity<ApiError> response = postBooking("42", new CreateBookingRequest(10L, List.of(1L)), ApiError.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().status()).isEqualTo(500);
        assertThat(bookingRepository.count()).isZero();
    }

    private <T> ResponseEntity<T> postBooking(String userIdHeader, CreateBookingRequest request, Class<T> responseType) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-User-Id", userIdHeader);
        return restTemplate.postForEntity("/api/v1/bookings", new HttpEntity<>(request, headers), responseType);
    }
}
