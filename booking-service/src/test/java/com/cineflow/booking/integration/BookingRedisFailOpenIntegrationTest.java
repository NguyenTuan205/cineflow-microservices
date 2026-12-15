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
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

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
        stubUnreachableRedis();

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

    @Test
    void shouldPreventDoubleBookingUnder20ConcurrentThreadsWhenRedisIsUnavailable() throws Exception {
        stubUnreachableRedis();

        Set<Long> heldSeatIds = ConcurrentHashMap.newKeySet();
        SHOWTIME_STUB_HANDLER.set(stubRequest -> {
            try {
                HoldSeatsRequest holdRequest = objectMapper.readValue(stubRequest.body(), HoldSeatsRequest.class);
                Long seatId = holdRequest.seatIds().getFirst();
                if (!heldSeatIds.add(seatId)) {
                    return new StubResponse(
                            409,
                            "{\"status\":409,\"error\":\"Conflict\",\"message\":\"Seat already held\"}"
                    );
                }
                HoldSeatsResponse response = new HoldSeatsResponse(
                        10L,
                        holdRequest.bookingId(),
                        holdRequest.lockExpiresAt(),
                        new BigDecimal("90000.00"),
                        List.of(new HoldSeatsResponse.HeldSeatItem(101L, seatId, "A1", new BigDecimal("90000.00")))
                );
                return new StubResponse(200, objectMapper.writeValueAsString(response));
            } catch (Exception ex) {
                throw new RuntimeException(ex);
            }
        });

        int threadCount = 20;
        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        CountDownLatch readyLatch = new CountDownLatch(threadCount);
        CountDownLatch startLatch = new CountDownLatch(1);
        AtomicInteger createdCount = new AtomicInteger();
        AtomicInteger conflictCount = new AtomicInteger();
        AtomicInteger otherCount = new AtomicInteger();
        List<Future<?>> futures = new ArrayList<>(threadCount);

        try {
            for (int i = 0; i < threadCount; i++) {
                final String userIdHeader = String.valueOf(i + 1L);
                futures.add(executor.submit(() -> {
                    readyLatch.countDown();
                    try {
                        startLatch.await();
                        HttpHeaders headers = new HttpHeaders();
                        headers.setContentType(MediaType.APPLICATION_JSON);
                        headers.set("X-User-Id", userIdHeader);
                        ResponseEntity<String> res = restTemplate.postForEntity(
                                "/api/v1/bookings",
                                new HttpEntity<>(new CreateBookingRequest(10L, List.of(1L)), headers),
                                String.class
                        );
                        if (res.getStatusCode() == HttpStatus.CREATED) {
                            createdCount.incrementAndGet();
                        } else if (res.getStatusCode() == HttpStatus.CONFLICT) {
                            conflictCount.incrementAndGet();
                        } else {
                            otherCount.incrementAndGet();
                        }
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                        otherCount.incrementAndGet();
                    }
                }));
            }

            assertThat(readyLatch.await(10, TimeUnit.SECONDS)).isTrue();
            startLatch.countDown();
            for (Future<?> future : futures) {
                future.get(15, TimeUnit.SECONDS);
            }
        } finally {
            executor.shutdownNow();
        }

        assertThat(createdCount.get()).isEqualTo(1);
        assertThat(conflictCount.get()).isEqualTo(threadCount - 1);
        assertThat(otherCount.get()).isZero();
        assertThat(SHOWTIME_REQUEST_COUNT.get()).isEqualTo(threadCount);
        assertThat(bookingRepository.count()).isEqualTo(1);
    }

    private void stubUnreachableRedis() throws InterruptedException {
        RLock failingLock = mock(RLock.class, withSettings().stubOnly());
        when(redissonClient.getLock(anyString())).thenReturn(failingLock);
        when(redissonClient.getMultiLock(any(RLock[].class))).thenReturn(failingLock);
        when(failingLock.tryLock(anyLong(), anyLong(), any(TimeUnit.class)))
                .thenThrow(new RedisConnectionException("Redis node unreachable"));
    }
}
