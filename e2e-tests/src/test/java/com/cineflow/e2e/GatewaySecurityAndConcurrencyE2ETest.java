package com.cineflow.e2e;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class GatewaySecurityAndConcurrencyE2ETest extends AbstractE2ETest {

    @Test
    void shouldRejectUnauthenticatedAndInternalRequestsAtGateway() {
        HttpResult unauthBooking = postJson(
                gatewayUrl("/api/v1/bookings"),
                Map.of("showtimeId", 1, "seatIds", List.of(1)),
                null,
                Map.of()
        );
        assertThat(unauthBooking.status()).isEqualTo(401);

        HttpResult unauthPayment = postJson(
                gatewayUrl("/api/v1/payments"),
                Map.of("bookingId", "00000000-0000-0000-0000-000000000001", "amount", 100000),
                null,
                Map.of("Idempotency-Key", "unauth-key")
        );
        assertThat(unauthPayment.status()).isEqualTo(401);

        HttpResult unauthMe = getJson(gatewayUrl("/api/v1/auth/me"), null);
        assertThat(unauthMe.status()).isEqualTo(401);

        AuthSession customer = registerAndLoginCustomer("e2e-sec-customer");
        HttpResult customerCreateMovie = postJson(
                gatewayUrl("/api/v1/movies"),
                Map.of("title", "Blocked", "durationMinutes", 90, "genre", "Drama", "releaseDate", "2026-01-01"),
                customer.token(),
                Map.of()
        );
        assertThat(customerCreateMovie.status()).isEqualTo(403);

        String adminToken = loginAsAdmin();
        HttpResult internalViaGateway = postJson(
                gatewayUrl("/internal/showtimes/1/seats/hold"),
                Map.of("bookingId", "00000000-0000-0000-0000-000000000001", "seatIds", List.of(1)),
                adminToken,
                Map.of()
        );
        assertThat(internalViaGateway.status()).isEqualTo(403);
    }

    @Test
    void shouldAllowOnlyOneBookingWhenConcurrentUsersRaceForSameSeatThroughGateway() throws Exception {
        String adminToken = loginAsAdmin();
        ShowtimeSetup showtime = createShowtimeWithSeats(adminToken, new BigDecimal("100000.00"));
        long targetSeatId = showtime.seatIds().get(0);

        int concurrentUsers = 20;
        List<AuthSession> customers = new ArrayList<>(concurrentUsers);
        for (int i = 0; i < concurrentUsers; i++) {
            customers.add(registerAndLoginCustomer("e2e-race-" + i));
        }

        List<Integer> statuses = runConcurrently(concurrentUsers, index -> {
            HttpResult res = postJson(
                    gatewayUrl("/api/v1/bookings"),
                    Map.of("showtimeId", showtime.showtimeId(), "seatIds", List.of(targetSeatId)),
                    customers.get(index).token(),
                    Map.of()
            );
            return res.status();
        });

        long createdCount = statuses.stream().filter(s -> s == 201).count();
        long conflictCount = statuses.stream().filter(s -> s == 409).count();

        assertThat(createdCount).isEqualTo(1);
        assertThat(conflictCount).isEqualTo(concurrentUsers - 1);
        assertSeatsStatus(showtime.showtimeId(), List.of(targetSeatId), "LOCKED");
    }

    @Test
    void shouldAvoidDeadlockWhenConcurrentUsersBookOverlappingSeatsInReverseOrder() throws Exception {
        String adminToken = loginAsAdmin();
        ShowtimeSetup showtime = createShowtimeWithSeats(adminToken, new BigDecimal("100000.00"));
        long seatA = showtime.seatIds().get(0);
        long seatB = showtime.seatIds().get(1);

        int threadCount = 10;
        List<AuthSession> customers = new ArrayList<>(threadCount);
        for (int i = 0; i < threadCount; i++) {
            customers.add(registerAndLoginCustomer("e2e-deadlock-" + i));
        }

        List<Integer> statuses = runConcurrently(threadCount, index -> {
            List<Long> pair = (index % 2 == 0) ? List.of(seatA, seatB) : List.of(seatB, seatA);
            HttpResult res = postJson(
                    gatewayUrl("/api/v1/bookings"),
                    Map.of("showtimeId", showtime.showtimeId(), "seatIds", pair),
                    customers.get(index).token(),
                    Map.of()
            );
            return res.status();
        });

        long createdCount = statuses.stream().filter(s -> s == 201).count();
        long conflictCount = statuses.stream().filter(s -> s == 409).count();

        assertThat(createdCount).isEqualTo(1);
        assertThat(conflictCount).isEqualTo(threadCount - 1);
        assertSeatsStatus(showtime.showtimeId(), List.of(seatA, seatB), "LOCKED");
    }

    private static List<Integer> runConcurrently(int threadCount, IndexedTask task) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threadCount);
        CountDownLatch ready = new CountDownLatch(threadCount);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Callable<Integer>> callables = new ArrayList<>(threadCount);
            for (int i = 0; i < threadCount; i++) {
                final int index = i;
                callables.add(() -> {
                    ready.countDown();
                    start.await(10, TimeUnit.SECONDS);
                    return task.run(index);
                });
            }
            List<Future<Integer>> futures = new ArrayList<>(threadCount);
            for (Callable<Integer> c : callables) {
                futures.add(pool.submit(c));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            List<Integer> results = new ArrayList<>(threadCount);
            for (Future<Integer> future : futures) {
                results.add(future.get(15, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    @FunctionalInterface
    private interface IndexedTask {
        int run(int index) throws Exception;
    }
}
