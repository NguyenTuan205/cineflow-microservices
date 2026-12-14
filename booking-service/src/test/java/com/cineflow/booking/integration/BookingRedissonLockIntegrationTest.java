package com.cineflow.booking.integration;

import com.cineflow.booking.dto.BookingResponse;
import com.cineflow.booking.dto.CreateBookingRequest;
import com.cineflow.booking.dto.HoldSeatsRequest;
import com.cineflow.booking.dto.HoldSeatsResponse;
import com.cineflow.booking.repository.BookingRepository;
import com.cineflow.common.error.ApiError;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class BookingRedissonLockIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private BookingRepository bookingRepository;

    @Autowired
    private CircuitBreaker showtimeHoldCircuitBreaker;

    @Autowired
    private RedissonClient redissonClient;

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
    void shouldAcquireSeatLocksDuringHoldAndReleaseInFinallyAfterCommit() {
        AtomicBoolean seat2LockedDuringCall = new AtomicBoolean(false);
        AtomicBoolean seat5LockedDuringCall = new AtomicBoolean(false);

        SHOWTIME_STUB_HANDLER.set(stubRequest -> {
            seat2LockedDuringCall.set(redissonClient.getLock("lock:showtime:10:seat:2").isLocked());
            seat5LockedDuringCall.set(redissonClient.getLock("lock:showtime:10:seat:5").isLocked());
            try {
                HoldSeatsRequest holdRequest = objectMapper.readValue(stubRequest.body(), HoldSeatsRequest.class);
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

        ResponseEntity<BookingResponse> response = postBooking("42", new CreateBookingRequest(10L, List.of(5L, 2L)), BookingResponse.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(seat2LockedDuringCall.get()).isTrue();
        assertThat(seat5LockedDuringCall.get()).isTrue();
        assertThat(redissonClient.getLock("lock:showtime:10:seat:2").isLocked()).isFalse();
        assertThat(redissonClient.getLock("lock:showtime:10:seat:5").isLocked()).isFalse();
        assertThat(bookingRepository.count()).isEqualTo(1);
    }

    @Test
    void shouldFailFastWith409WithoutCallingShowtimeWhenAnySeatLockIsHeld() throws Exception {
        CountDownLatch lockAcquired = new CountDownLatch(1);
        CountDownLatch releaseLock = new CountDownLatch(1);
        ExecutorService executor = Executors.newSingleThreadExecutor();

        try {
            Future<?> lockHolder = executor.submit(() -> {
                RLock competingLock = redissonClient.getLock("lock:showtime:10:seat:5");
                try {
                    if (competingLock.tryLock(1, 10, TimeUnit.SECONDS)) {
                        lockAcquired.countDown();
                        releaseLock.await(10, TimeUnit.SECONDS);
                    }
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                } finally {
                    if (competingLock.isHeldByCurrentThread()) {
                        competingLock.unlock();
                    }
                }
            });

            assertThat(lockAcquired.await(5, TimeUnit.SECONDS)).isTrue();

            ResponseEntity<ApiError> conflict = postBooking("42", new CreateBookingRequest(10L, List.of(5L, 2L)), ApiError.class);

            assertThat(conflict.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
            assertThat(conflict.getBody()).isNotNull();
            assertThat(conflict.getBody().status()).isEqualTo(409);
            assertThat(SHOWTIME_REQUEST_COUNT.get()).isZero();
            assertThat(redissonClient.getLock("lock:showtime:10:seat:2").isLocked()).isFalse();

            releaseLock.countDown();
            lockHolder.get(5, TimeUnit.SECONDS);
        } finally {
            releaseLock.countDown();
            executor.shutdown();
            executor.awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    @Test
    void shouldPreventDeadlockWhenConcurrentRequestsBookOverlappingSeatsInOppositeOrder() throws Exception {
        CountDownLatch firstEnteredShowtime = new CountDownLatch(1);
        CountDownLatch releaseFirstCall = new CountDownLatch(1);

        SHOWTIME_STUB_HANDLER.set(stubRequest -> {
            firstEnteredShowtime.countDown();
            try {
                releaseFirstCall.await(5, TimeUnit.SECONDS);
                HoldSeatsRequest holdRequest = objectMapper.readValue(stubRequest.body(), HoldSeatsRequest.class);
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

        ExecutorService executor = Executors.newFixedThreadPool(2);
        AtomicInteger createdCount = new AtomicInteger();
        AtomicInteger conflictCount = new AtomicInteger();

        try {
            Future<?> first = executor.submit(() -> {
                ResponseEntity<String> res = postBooking("101", new CreateBookingRequest(10L, List.of(2L, 5L)), String.class);
                if (res.getStatusCode() == HttpStatus.CREATED) {
                    createdCount.incrementAndGet();
                } else if (res.getStatusCode() == HttpStatus.CONFLICT) {
                    conflictCount.incrementAndGet();
                }
            });

            assertThat(firstEnteredShowtime.await(5, TimeUnit.SECONDS)).isTrue();

            Future<?> second = executor.submit(() -> {
                ResponseEntity<String> res = postBooking("102", new CreateBookingRequest(10L, List.of(5L, 2L)), String.class);
                if (res.getStatusCode() == HttpStatus.CREATED) {
                    createdCount.incrementAndGet();
                } else if (res.getStatusCode() == HttpStatus.CONFLICT) {
                    conflictCount.incrementAndGet();
                }
            });

            // Second request fails fast with 409 while first is still holding locks
            second.get(5, TimeUnit.SECONDS);
            releaseFirstCall.countDown();
            first.get(5, TimeUnit.SECONDS);
        } finally {
            releaseFirstCall.countDown();
            executor.shutdownNow();
        }

        assertThat(createdCount.get()).isEqualTo(1);
        assertThat(conflictCount.get()).isEqualTo(1);
        assertThat(SHOWTIME_REQUEST_COUNT.get()).isEqualTo(1);
        assertThat(redissonClient.getLock("lock:showtime:10:seat:2").isLocked()).isFalse();
        assertThat(redissonClient.getLock("lock:showtime:10:seat:5").isLocked()).isFalse();
    }

    private <T> ResponseEntity<T> postBooking(String userIdHeader, CreateBookingRequest request, Class<T> responseType) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-User-Id", userIdHeader);
        return restTemplate.postForEntity("/api/v1/bookings", new HttpEntity<>(request, headers), responseType);
    }
}
