package com.cineflow.booking.service;

import com.cineflow.booking.config.BookingProperties;
import com.cineflow.booking.exception.SeatUnavailableException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.redisson.client.RedisException;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

@Slf4j
@Component
@RequiredArgsConstructor
public class SeatLockManager {

    private static final String LOCK_KEY_FORMAT = "lock:showtime:%d:seat:%d";

    private final RedissonClient redissonClient;
    private final BookingProperties bookingProperties;

    public <T> T executeWithSeatLocks(Long showtimeId, List<Long> seatIds, Supplier<T> action) {
        List<Long> sortedSeatIds = seatIds.stream().sorted().toList();
        RLock[] seatLocks = sortedSeatIds.stream()
                .map(seatId -> redissonClient.getLock(LOCK_KEY_FORMAT.formatted(showtimeId, seatId)))
                .toArray(RLock[]::new);
        RLock multiLock = redissonClient.getMultiLock(seatLocks);

        boolean acquired;
        try {
            BookingProperties.LockProperties lockProps = bookingProperties.lock();
            acquired = multiLock.tryLock(
                    lockProps.waitTime().toMillis(),
                    lockProps.leaseTime().toMillis(),
                    TimeUnit.MILLISECONDS
            );
        } catch (RedisException ex) {
            log.warn(
                    "Redis unavailable while acquiring seat locks for showtime={} seats={}; proceeding fail-open",
                    showtimeId,
                    sortedSeatIds,
                    ex
            );
            return action.get();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new SeatUnavailableException("Interrupted while acquiring seat lock. Please try again.");
        }

        if (!acquired) {
            throw new SeatUnavailableException(
                    "Selected seats are currently being processed by another user. Please try again."
            );
        }

        try {
            return action.get();
        } finally {
            safeUnlock(multiLock, showtimeId, sortedSeatIds);
        }
    }

    private void safeUnlock(RLock multiLock, Long showtimeId, List<Long> sortedSeatIds) {
        try {
            multiLock.unlock();
        } catch (IllegalMonitorStateException | RedisException ex) {
            log.warn(
                    "Failed to release seat locks for showtime={} seats={} (lease may have expired or Redis unavailable)",
                    showtimeId,
                    sortedSeatIds,
                    ex
            );
        }
    }
}
