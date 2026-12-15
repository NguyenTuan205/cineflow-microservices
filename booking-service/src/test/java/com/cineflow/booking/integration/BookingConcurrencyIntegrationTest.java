package com.cineflow.booking.integration;

import com.cineflow.booking.dto.CreateBookingRequest;
import com.cineflow.booking.dto.HoldSeatsRequest;
import com.cineflow.booking.dto.HoldSeatsResponse;
import com.cineflow.booking.repository.BookingRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class BookingConcurrencyIntegrationTest extends AbstractIntegrationTest {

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
    void shouldAllowOnlyOneWinnerWhen50ThreadsCompeteForSameSeat() throws Exception {
        Map<Long, UUID> heldSeats = new ConcurrentHashMap<>();
        configureStatefulShowtimeStub(10L, heldSeats, 25L);

        int threadCount = 50;
        ConcurrencyResult result = runConcurrentBookings(
                threadCount,
                index -> new CreateBookingRequest(10L, List.of(1L))
        );

        assertThat(result.createdCount()).isEqualTo(1);
        assertThat(result.conflictCount()).isEqualTo(threadCount - 1);
        assertThat(result.otherCount()).isZero();
        assertThat(bookingRepository.count()).isEqualTo(1);
        assertThat(SHOWTIME_REQUEST_COUNT.get()).isLessThan(threadCount);
        assertThat(redissonClient.getLock("lock:showtime:10:seat:1").isLocked()).isFalse();
    }

    @Test
    void shouldPreventDeadlockWhen20ThreadsBookOverlappingSeatsInOppositeOrder() throws Exception {
        Map<Long, UUID> heldSeats = new ConcurrentHashMap<>();
        configureStatefulShowtimeStub(20L, heldSeats, 25L);

        int threadCount = 20;
        ConcurrencyResult result = runConcurrentBookings(
                threadCount,
                index -> new CreateBookingRequest(20L, index % 2 == 0 ? List.of(1L, 2L) : List.of(2L, 1L))
        );

        assertThat(result.createdCount()).isEqualTo(1);
        assertThat(result.conflictCount()).isEqualTo(threadCount - 1);
        assertThat(result.otherCount()).isZero();
        assertThat(bookingRepository.count()).isEqualTo(1);
        assertThat(redissonClient.getLock("lock:showtime:20:seat:1").isLocked()).isFalse();
        assertThat(redissonClient.getLock("lock:showtime:20:seat:2").isLocked()).isFalse();
    }

    @Test
    void shouldRejectPartiallyOverlappingBookingsAtomicallyAndKeepNonOverlappingSeatBookable() throws Exception {
        Map<Long, UUID> heldSeats = new ConcurrentHashMap<>();
        configureStatefulShowtimeStub(30L, heldSeats, 25L);

        int threadCount = 20;
        ConcurrencyResult result = runConcurrentBookings(
                threadCount,
                index -> new CreateBookingRequest(30L, index % 2 == 0 ? List.of(1L, 2L) : List.of(2L, 3L))
        );

        assertThat(result.createdCount()).isEqualTo(1);
        assertThat(result.conflictCount()).isEqualTo(threadCount - 1);
        assertThat(result.otherCount()).isZero();
        assertThat(bookingRepository.count()).isEqualTo(1);
        assertThat(heldSeats).containsKey(2L);
        assertThat(heldSeats).hasSize(2);

        // All Redis locks must be released cleanly
        assertThat(redissonClient.getLock("lock:showtime:30:seat:1").isLocked()).isFalse();
        assertThat(redissonClient.getLock("lock:showtime:30:seat:2").isLocked()).isFalse();
        assertThat(redissonClient.getLock("lock:showtime:30:seat:3").isLocked()).isFalse();

        // The non-overlapping seat from the losing request (A3 if [A1,A2] won, or A1 if [A2,A3] won) must remain bookable
        Long unheldSeatId = heldSeats.containsKey(1L) ? 3L : 1L;
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-User-Id", "999");

        ResponseEntity<String> followUp = restTemplate.postForEntity(
                "/api/v1/bookings",
                new HttpEntity<>(new CreateBookingRequest(30L, List.of(unheldSeatId)), headers),
                String.class
        );
        assertThat(followUp.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(bookingRepository.count()).isEqualTo(2);
    }

    private ConcurrencyResult runConcurrentBookings(
            int threadCount,
            java.util.function.IntFunction<CreateBookingRequest> requestFactory
    ) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        CountDownLatch readyLatch = new CountDownLatch(threadCount);
        CountDownLatch startLatch = new CountDownLatch(1);

        AtomicInteger createdCount = new AtomicInteger();
        AtomicInteger conflictCount = new AtomicInteger();
        AtomicInteger otherCount = new AtomicInteger();
        List<Future<?>> futures = new ArrayList<>(threadCount);

        try {
            for (int i = 0; i < threadCount; i++) {
                final int index = i;
                final String userIdHeader = String.valueOf(i + 1L);
                futures.add(executor.submit(() -> {
                    readyLatch.countDown();
                    try {
                        startLatch.await();
                        HttpHeaders headers = new HttpHeaders();
                        headers.setContentType(MediaType.APPLICATION_JSON);
                        headers.set("X-User-Id", userIdHeader);

                        ResponseEntity<String> response = restTemplate.postForEntity(
                                "/api/v1/bookings",
                                new HttpEntity<>(requestFactory.apply(index), headers),
                                String.class
                        );

                        if (response.getStatusCode() == HttpStatus.CREATED) {
                            createdCount.incrementAndGet();
                        } else if (response.getStatusCode() == HttpStatus.CONFLICT) {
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

        return new ConcurrencyResult(createdCount.get(), conflictCount.get(), otherCount.get());
    }

    private void configureStatefulShowtimeStub(Long showtimeId, Map<Long, UUID> heldSeats, long delayMs) {
        Object seatMonitor = new Object();
        SHOWTIME_STUB_HANDLER.set(stubRequest -> {
            try {
                if (delayMs > 0) {
                    Thread.sleep(delayMs);
                }
                HoldSeatsRequest holdRequest = objectMapper.readValue(stubRequest.body(), HoldSeatsRequest.class);
                synchronized (seatMonitor) {
                    for (Long seatId : holdRequest.seatIds()) {
                        if (heldSeats.containsKey(seatId)) {
                            return new StubResponse(
                                    409,
                                    "{\"status\":409,\"error\":\"Conflict\",\"message\":\"Seats are no longer available\"}"
                            );
                        }
                    }
                    for (Long seatId : holdRequest.seatIds()) {
                        heldSeats.put(seatId, holdRequest.bookingId());
                    }
                }

                BigDecimal seatPrice = new BigDecimal("90000.00");
                List<HoldSeatsResponse.HeldSeatItem> items = holdRequest.seatIds().stream()
                        .map(seatId -> new HoldSeatsResponse.HeldSeatItem(
                                100L + seatId,
                                seatId,
                                "A" + seatId,
                                seatPrice
                        ))
                        .toList();
                HoldSeatsResponse response = new HoldSeatsResponse(
                        showtimeId,
                        holdRequest.bookingId(),
                        holdRequest.lockExpiresAt(),
                        seatPrice.multiply(BigDecimal.valueOf(items.size())),
                        items
                );
                return new StubResponse(200, objectMapper.writeValueAsString(response));
            } catch (Exception ex) {
                throw new RuntimeException(ex);
            }
        });
    }

    private record ConcurrencyResult(int createdCount, int conflictCount, int otherCount) {
    }
}
