package com.cineflow.booking.integration;

import com.cineflow.booking.dto.BookingResponse;
import com.cineflow.booking.dto.CreateBookingRequest;
import com.cineflow.booking.dto.HoldSeatsRequest;
import com.cineflow.booking.dto.HoldSeatsResponse;
import com.cineflow.booking.entity.BookingStatus;
import com.cineflow.booking.repository.BookingRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.redisson.client.RedisConnectionException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BookingRedisFailOpenIntegrationTest extends AbstractIntegrationTest {

    @MockitoBean
    private RedissonClient redissonClient;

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
    void shouldCreateBookingFailOpenWhenRedisIsUnavailable() throws Exception {
        RLock failingLock = mock(RLock.class);
        when(redissonClient.getLock(anyString())).thenReturn(failingLock);
        when(redissonClient.getMultiLock(any(RLock[].class))).thenReturn(failingLock);
        when(failingLock.tryLock(anyLong(), anyLong(), any(TimeUnit.class)))
                .thenThrow(new RedisConnectionException("Redis node unreachable"));

        SHOWTIME_STUB_HANDLER.set(stubRequest -> {
            try {
                HoldSeatsRequest holdRequest = objectMapper.readValue(stubRequest.body(), HoldSeatsRequest.class);
                HoldSeatsResponse response = new HoldSeatsResponse(
                        10L,
                        holdRequest.bookingId(),
                        holdRequest.lockExpiresAt(),
                        new BigDecimal("90000.00"),
                        List.of(new HoldSeatsResponse.HeldSeatItem(101L, 1L, "A1", new BigDecimal("90000.00")))
                );
                return new StubResponse(200, objectMapper.writeValueAsString(response));
            } catch (Exception ex) {
                throw new RuntimeException(ex);
            }
        });

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-User-Id", "42");

        ResponseEntity<BookingResponse> response = restTemplate.postForEntity(
                "/api/v1/bookings",
                new HttpEntity<>(new CreateBookingRequest(10L, List.of(1L)), headers),
                BookingResponse.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().status()).isEqualTo(BookingStatus.PENDING);
        assertThat(SHOWTIME_REQUEST_COUNT.get()).isEqualTo(1);
        assertThat(bookingRepository.count()).isEqualTo(1);
    }
}
