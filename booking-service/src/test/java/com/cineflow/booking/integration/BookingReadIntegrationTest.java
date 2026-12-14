package com.cineflow.booking.integration;

import com.cineflow.booking.dto.BookingResponse;
import com.cineflow.booking.entity.Booking;
import com.cineflow.booking.entity.BookingItem;
import com.cineflow.booking.entity.BookingStatus;
import com.cineflow.booking.repository.BookingRepository;
import com.cineflow.common.error.ApiError;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class BookingReadIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private BookingRepository bookingRepository;

    @BeforeEach
    void resetState() {
        bookingRepository.deleteAll();
    }

    @Test
    void shouldReturnBookingDetailsForOwnerWithVietnamTimestamps() {
        Booking saved = saveBooking(
                42L,
                10L,
                BookingStatus.PENDING,
                Instant.now().minusSeconds(60),
                Instant.now().plusSeconds(540),
                "A1",
                "A2"
        );

        ResponseEntity<BookingResponse> response = exchangeGet(
                "/api/v1/bookings/" + saved.getId(),
                "42",
                BookingResponse.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        BookingResponse body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.bookingId()).isEqualTo(saved.getId());
        assertThat(body.userId()).isEqualTo(42L);
        assertThat(body.showtimeId()).isEqualTo(10L);
        assertThat(body.status()).isEqualTo(BookingStatus.PENDING);
        assertThat(body.totalAmount()).isEqualByComparingTo("180000.00");
        assertThat(body.expiresAt().getOffset()).isEqualTo(ZoneOffset.ofHours(7));
        assertThat(body.createdAt().getOffset()).isEqualTo(ZoneOffset.ofHours(7));
        assertThat(body.items()).hasSize(2);
        assertThat(body.items())
                .extracting("seatCode")
                .containsExactlyInAnyOrder("A1", "A2");
        assertThat(body.items()).allSatisfy(item -> {
            assertThat(item.showtimeSeatId()).isNotNull();
            assertThat(item.price()).isEqualByComparingTo("90000.00");
        });
    }

    @Test
    void shouldReturn403WhenRequestingAnotherUsersBookingAnd404WhenMissing() {
        Booking saved = saveBooking(
                42L,
                10L,
                BookingStatus.PENDING,
                Instant.now().minusSeconds(30),
                Instant.now().plusSeconds(570),
                "A1"
        );

        ResponseEntity<ApiError> forbidden = exchangeGet(
                "/api/v1/bookings/" + saved.getId(),
                "99",
                ApiError.class
        );
        assertThat(forbidden.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(forbidden.getBody()).isNotNull();
        assertThat(forbidden.getBody().status()).isEqualTo(403);

        ResponseEntity<ApiError> notFound = exchangeGet(
                "/api/v1/bookings/" + UUID.randomUUID(),
                "42",
                ApiError.class
        );
        assertThat(notFound.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(notFound.getBody()).isNotNull();
        assertThat(notFound.getBody().status()).isEqualTo(404);
    }

    @Test
    void shouldReturn400WhenUserIdHeaderIsMissingOrInvalidOnReadEndpoints() {
        UUID someId = UUID.randomUUID();

        ResponseEntity<ApiError> missingOnDetail = restTemplate.getForEntity(
                "/api/v1/bookings/" + someId,
                ApiError.class
        );
        assertThat(missingOnDetail.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        ResponseEntity<ApiError> invalidOnDetail = exchangeGet("/api/v1/bookings/" + someId, "0", ApiError.class);
        assertThat(invalidOnDetail.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        ResponseEntity<ApiError> missingOnList = restTemplate.getForEntity("/api/v1/bookings", ApiError.class);
        assertThat(missingOnList.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        ResponseEntity<ApiError> invalidOnList = exchangeGet("/api/v1/bookings", "abc", ApiError.class);
        assertThat(invalidOnList.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void shouldListOnlyCallersBookingsOrderedNewestFirstAndFilterByStatus() {
        Instant now = Instant.now();
        Booking olderPending = saveBooking(42L, 10L, BookingStatus.PENDING, now.minusSeconds(300), now.plusSeconds(300), "A1");
        Booking newerConfirmed = saveBooking(42L, 11L, BookingStatus.CONFIRMED, now.minusSeconds(60), now.plusSeconds(540), "B2");
        Booking newestExpired = saveBooking(42L, 12L, BookingStatus.EXPIRED, now.minusSeconds(10), now.minusSeconds(5), "C3");
        saveBooking(99L, 10L, BookingStatus.PENDING, now.minusSeconds(5), now.plusSeconds(595), "D4");

        ResponseEntity<List<BookingResponse>> allBookings = exchangeGetList("/api/v1/bookings", "42");
        assertThat(allBookings.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(allBookings.getBody()).isNotNull();
        assertThat(allBookings.getBody())
                .extracting(BookingResponse::bookingId)
                .containsExactly(newestExpired.getId(), newerConfirmed.getId(), olderPending.getId());
        assertThat(allBookings.getBody()).allSatisfy(b -> {
            assertThat(b.userId()).isEqualTo(42L);
            assertThat(b.createdAt().getOffset()).isEqualTo(ZoneOffset.ofHours(7));
            assertThat(b.expiresAt().getOffset()).isEqualTo(ZoneOffset.ofHours(7));
            assertThat(b.items()).isNotEmpty();
        });

        ResponseEntity<List<BookingResponse>> confirmedOnly = exchangeGetList("/api/v1/bookings?status=CONFIRMED", "42");
        assertThat(confirmedOnly.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(confirmedOnly.getBody()).isNotNull();
        assertThat(confirmedOnly.getBody())
                .extracting(BookingResponse::bookingId)
                .containsExactly(newerConfirmed.getId());

        ResponseEntity<ApiError> invalidStatus = exchangeGet("/api/v1/bookings?status=UNKNOWN", "42", ApiError.class);
        assertThat(invalidStatus.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(invalidStatus.getBody()).isNotNull();
        assertThat(invalidStatus.getBody().status()).isEqualTo(400);
    }

    private Booking saveBooking(
            Long userId,
            Long showtimeId,
            BookingStatus status,
            Instant createdAt,
            Instant expiresAt,
            String... seatCodes
    ) {
        BigDecimal price = new BigDecimal("90000.00");
        Booking booking = Booking.builder()
                .id(UUID.randomUUID())
                .userId(userId)
                .showtimeId(showtimeId)
                .totalAmount(price.multiply(BigDecimal.valueOf(seatCodes.length)))
                .status(status)
                .createdAt(createdAt)
                .expiresAt(expiresAt)
                .build();

        long nextShowtimeSeatId = 100L;
        for (String seatCode : seatCodes) {
            booking.addItem(BookingItem.builder()
                    .showtimeSeatId(nextShowtimeSeatId++)
                    .seatCode(seatCode)
                    .price(price)
                    .build());
        }
        return bookingRepository.saveAndFlush(booking);
    }

    private <T> ResponseEntity<T> exchangeGet(String url, String userIdHeader, Class<T> responseType) {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-User-Id", userIdHeader);
        return restTemplate.exchange(url, HttpMethod.GET, new HttpEntity<>(headers), responseType);
    }

    private ResponseEntity<List<BookingResponse>> exchangeGetList(String url, String userIdHeader) {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-User-Id", userIdHeader);
        return restTemplate.exchange(
                url,
                HttpMethod.GET,
                new HttpEntity<>(headers),
                new ParameterizedTypeReference<>() {}
        );
    }
}
