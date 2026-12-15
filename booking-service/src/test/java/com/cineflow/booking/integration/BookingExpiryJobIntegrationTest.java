package com.cineflow.booking.integration;

import com.cineflow.booking.entity.Booking;
import com.cineflow.booking.entity.BookingItem;
import com.cineflow.booking.entity.BookingStatus;
import com.cineflow.booking.entity.OutboxEvent;
import com.cineflow.booking.entity.OutboxStatus;
import com.cineflow.booking.repository.BookingRepository;
import com.cineflow.booking.repository.OutboxEventRepository;
import com.cineflow.booking.service.BookingExpiryService;
import com.cineflow.common.event.BookingExpiredEvent;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

@TestPropertySource(properties = {
        "booking.expiry.enabled=false",
        "booking.expiry.batch-size=2"
})
class BookingExpiryJobIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private BookingExpiryService bookingExpiryService;

    @Autowired
    private BookingRepository bookingRepository;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private ObjectMapper objectMapper;

    @BeforeEach
    void resetState() {
        outboxEventRepository.deleteAll();
        bookingRepository.deleteAll();
    }

    @Test
    void shouldExpireOverduePendingBookingsInBatchesAndPersistOutboxEventsAtomically() throws Exception {
        Instant now = Instant.now();
        Booking oldestOverdue = saveBooking(1L, 10L, BookingStatus.PENDING, now.minusSeconds(180), 101L, 102L);
        Booking secondOverdue = saveBooking(2L, 10L, BookingStatus.PENDING, now.minusSeconds(120), 103L);
        Booking thirdOverdue = saveBooking(3L, 11L, BookingStatus.PENDING, now.minusSeconds(60), 104L);

        // Should NOT be touched by expiry sweep
        Booking activePending = saveBooking(4L, 10L, BookingStatus.PENDING, now.plusSeconds(300), 105L);
        Booking confirmedOverdue = saveBooking(5L, 10L, BookingStatus.CONFIRMED, now.minusSeconds(120), 106L);
        Booking cancelledOverdue = saveBooking(6L, 10L, BookingStatus.CANCELLED, now.minusSeconds(120), 107L);
        Booking alreadyExpired = saveBooking(7L, 10L, BookingStatus.EXPIRED, now.minusSeconds(120), 108L);

        // First batch processes up to batch-size (2) oldest overdue PENDING bookings
        int firstBatchExpired = bookingExpiryService.expireOverdueBookings();
        assertThat(firstBatchExpired).isEqualTo(2);

        assertThat(bookingRepository.findById(oldestOverdue.getId()).orElseThrow().getStatus())
                .isEqualTo(BookingStatus.EXPIRED);
        assertThat(bookingRepository.findById(secondOverdue.getId()).orElseThrow().getStatus())
                .isEqualTo(BookingStatus.EXPIRED);
        assertThat(bookingRepository.findById(thirdOverdue.getId()).orElseThrow().getStatus())
                .isEqualTo(BookingStatus.PENDING);

        List<OutboxEvent> firstBatchEvents = outboxEventRepository.findAll();
        assertThat(firstBatchEvents).hasSize(2);

        OutboxEvent oldestOutbox = firstBatchEvents.stream()
                .filter(e -> e.getAggregateId().equals(oldestOverdue.getId().toString()))
                .findFirst()
                .orElseThrow();
        assertThat(oldestOutbox.getAggregateType()).isEqualTo("BOOKING");
        assertThat(oldestOutbox.getEventType()).isEqualTo("BOOKING_EXPIRED");
        assertThat(oldestOutbox.getStatus()).isEqualTo(OutboxStatus.NEW);

        BookingExpiredEvent decodedPayload = objectMapper.readValue(oldestOutbox.getPayload(), BookingExpiredEvent.class);
        assertThat(decodedPayload.eventId()).isEqualTo(oldestOutbox.getId());
        assertThat(decodedPayload.bookingId()).isEqualTo(oldestOverdue.getId());
        assertThat(decodedPayload.showtimeId()).isEqualTo(10L);
        assertThat(decodedPayload.userId()).isEqualTo(1L);
        assertThat(decodedPayload.showtimeSeatIds()).containsExactlyInAnyOrder(101L, 102L);
        assertThat(decodedPayload.expiredAt()).isNotNull();

        // Second batch picks up the 3rd overdue booking
        int secondBatchExpired = bookingExpiryService.expireOverdueBookings();
        assertThat(secondBatchExpired).isEqualTo(1);
        assertThat(bookingRepository.findById(thirdOverdue.getId()).orElseThrow().getStatus())
                .isEqualTo(BookingStatus.EXPIRED);
        assertThat(outboxEventRepository.count()).isEqualTo(3);

        // Third run is idempotent: nothing left to expire and no duplicate outbox events
        int thirdBatchExpired = bookingExpiryService.expireOverdueBookings();
        assertThat(thirdBatchExpired).isZero();
        assertThat(outboxEventRepository.count()).isEqualTo(3);

        // Untouched bookings keep their original statuses
        assertThat(bookingRepository.findById(activePending.getId()).orElseThrow().getStatus())
                .isEqualTo(BookingStatus.PENDING);
        assertThat(bookingRepository.findById(confirmedOverdue.getId()).orElseThrow().getStatus())
                .isEqualTo(BookingStatus.CONFIRMED);
        assertThat(bookingRepository.findById(cancelledOverdue.getId()).orElseThrow().getStatus())
                .isEqualTo(BookingStatus.CANCELLED);
        assertThat(bookingRepository.findById(alreadyExpired.getId()).orElseThrow().getStatus())
                .isEqualTo(BookingStatus.EXPIRED);
    }

    @Test
    void shouldAvoidDuplicateExpiryWhenTwoWorkersSweepConcurrently() throws Exception {
        Instant expiredTime = Instant.now().minusSeconds(120);
        for (int i = 1; i <= 4; i++) {
            saveBooking((long) i, 10L, BookingStatus.PENDING, expiredTime.plusSeconds(i), 200L + i);
        }

        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch readyLatch = new CountDownLatch(2);
        CountDownLatch startLatch = new CountDownLatch(1);
        try {
            Future<Integer> worker1 = executor.submit(() -> {
                readyLatch.countDown();
                startLatch.await();
                return bookingExpiryService.expireOverdueBookings();
            });
            Future<Integer> worker2 = executor.submit(() -> {
                readyLatch.countDown();
                startLatch.await();
                return bookingExpiryService.expireOverdueBookings();
            });

            assertThat(readyLatch.await(5, TimeUnit.SECONDS)).isTrue();
            startLatch.countDown();

            int totalExpired = worker1.get(10, TimeUnit.SECONDS) + worker2.get(10, TimeUnit.SECONDS);
            assertThat(totalExpired).isEqualTo(4);
        } finally {
            executor.shutdownNow();
        }

        List<OutboxEvent> events = outboxEventRepository.findAll();
        assertThat(events).hasSize(4);
        Set<String> distinctAggregateIds = events.stream()
                .map(OutboxEvent::getAggregateId)
                .collect(Collectors.toSet());
        assertThat(distinctAggregateIds).hasSize(4);
    }

    private Booking saveBooking(
            Long userId,
            Long showtimeId,
            BookingStatus status,
            Instant expiresAt,
            Long... showtimeSeatIds
    ) {
        BigDecimal price = new BigDecimal("90000.00");
        Booking booking = Booking.builder()
                .id(UUID.randomUUID())
                .userId(userId)
                .showtimeId(showtimeId)
                .totalAmount(price.multiply(BigDecimal.valueOf(showtimeSeatIds.length)))
                .status(status)
                .expiresAt(expiresAt)
                .build();

        int idx = 1;
        for (Long showtimeSeatId : showtimeSeatIds) {
            booking.addItem(BookingItem.builder()
                    .showtimeSeatId(showtimeSeatId)
                    .seatCode("A" + idx++)
                    .price(price)
                    .build());
        }
        return bookingRepository.saveAndFlush(booking);
    }
}
