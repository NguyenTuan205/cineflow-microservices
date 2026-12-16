package com.cineflow.booking.unit;

import com.cineflow.booking.config.BookingProperties;
import com.cineflow.booking.exception.SeatUnavailableException;
import com.cineflow.booking.service.SeatLockManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.redisson.client.RedisConnectionException;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SeatLockManagerTest {

    @Mock
    private RedissonClient redissonClient;

    @Mock
    private RLock lock1;

    @Mock
    private RLock lock2;

    @Mock
    private RLock lock5;

    @Mock
    private RLock multiLock;

    private SeatLockManager seatLockManager;

    @BeforeEach
    void setUp() {
        BookingProperties properties = new BookingProperties(
                Duration.ofMinutes(10),
                new BookingProperties.LockProperties(Duration.ZERO, Duration.ofSeconds(5)),
                new BookingProperties.CircuitBreakerProperties(10, 50f, Duration.ofSeconds(15)),
                new BookingProperties.ExpiryProperties(false, Duration.ofSeconds(30), 50),
                new BookingProperties.AntiHoardingProperties(Duration.ofMinutes(5), 3),
                null
        );
        seatLockManager = new SeatLockManager(redissonClient, properties);
    }

    @Test
    void shouldSortSeatIdsAscendingBeforeBuildingMultiLockAndUnlockAfterAction() throws Exception {
        when(redissonClient.getLock("lock:showtime:10:seat:1")).thenReturn(lock1);
        when(redissonClient.getLock("lock:showtime:10:seat:2")).thenReturn(lock2);
        when(redissonClient.getLock("lock:showtime:10:seat:5")).thenReturn(lock5);
        when(redissonClient.getMultiLock(lock1, lock2, lock5)).thenReturn(multiLock);
        when(multiLock.tryLock(0L, 5000L, TimeUnit.MILLISECONDS)).thenReturn(true);

        String result = seatLockManager.executeWithSeatLocks(10L, List.of(5L, 1L, 2L), () -> "booked");

        assertThat(result).isEqualTo("booked");
        InOrder inOrder = inOrder(redissonClient, multiLock);
        inOrder.verify(redissonClient).getLock("lock:showtime:10:seat:1");
        inOrder.verify(redissonClient).getLock("lock:showtime:10:seat:2");
        inOrder.verify(redissonClient).getLock("lock:showtime:10:seat:5");
        inOrder.verify(redissonClient).getMultiLock(lock1, lock2, lock5);
        inOrder.verify(multiLock).tryLock(0L, 5000L, TimeUnit.MILLISECONDS);
        inOrder.verify(multiLock).unlock();
    }

    @Test
    void shouldThrowSeatUnavailableWhenLockNotAcquired() throws Exception {
        when(redissonClient.getLock("lock:showtime:10:seat:2")).thenReturn(lock2);
        when(redissonClient.getMultiLock(lock2)).thenReturn(multiLock);
        when(multiLock.tryLock(0L, 5000L, TimeUnit.MILLISECONDS)).thenReturn(false);

        assertThatThrownBy(() -> seatLockManager.executeWithSeatLocks(10L, List.of(2L), () -> "booked"))
                .isInstanceOf(SeatUnavailableException.class);

        verify(multiLock, never()).unlock();
    }

    @Test
    void shouldProceedFailOpenWhenRedisThrowsDuringTryLock() throws Exception {
        when(redissonClient.getLock("lock:showtime:10:seat:2")).thenReturn(lock2);
        when(redissonClient.getMultiLock(lock2)).thenReturn(multiLock);
        when(multiLock.tryLock(0L, 5000L, TimeUnit.MILLISECONDS))
                .thenThrow(new RedisConnectionException("Unable to connect to Redis"));

        String result = seatLockManager.executeWithSeatLocks(10L, List.of(2L), () -> "fallback-success");

        assertThat(result).isEqualTo("fallback-success");
        verify(multiLock, never()).unlock();
    }

    @Test
    void shouldNotMaskPrimaryResultWhenUnlockFailsDueToExpiredLease() throws Exception {
        when(redissonClient.getLock("lock:showtime:10:seat:2")).thenReturn(lock2);
        when(redissonClient.getMultiLock(lock2)).thenReturn(multiLock);
        when(multiLock.tryLock(0L, 5000L, TimeUnit.MILLISECONDS)).thenReturn(true);
        doThrow(new IllegalMonitorStateException("Lock lease expired")).when(multiLock).unlock();

        String result = seatLockManager.executeWithSeatLocks(10L, List.of(2L), () -> "booked");

        assertThat(result).isEqualTo("booked");
        verify(multiLock).unlock();
    }

    @Test
    void shouldStillReleaseLockWhenActionThrowsException() throws Exception {
        when(redissonClient.getLock("lock:showtime:10:seat:2")).thenReturn(lock2);
        when(redissonClient.getMultiLock(any(RLock[].class))).thenReturn(multiLock);
        when(multiLock.tryLock(0L, 5000L, TimeUnit.MILLISECONDS)).thenReturn(true);

        assertThatThrownBy(() -> seatLockManager.executeWithSeatLocks(10L, List.of(2L), () -> {
            throw new IllegalStateException("downstream failed");
        })).isInstanceOf(IllegalStateException.class);

        verify(multiLock).unlock();
    }
}
