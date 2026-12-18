package com.cineflow.booking.service;

import com.cineflow.booking.config.BookingProperties;
import com.cineflow.booking.entity.Booking;
import com.cineflow.booking.entity.BookingItem;
import com.cineflow.booking.entity.BookingStatus;
import com.cineflow.booking.entity.OutboxEvent;
import com.cineflow.booking.entity.OutboxStatus;
import com.cineflow.booking.messaging.OutboxTraceContextSupport;
import com.cineflow.booking.repository.BookingItemRepository;
import com.cineflow.booking.repository.BookingRepository;
import com.cineflow.booking.repository.OutboxEventRepository;
import com.cineflow.common.event.BookingExpiredEvent;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class BookingExpiryService {

    private static final String AGGREGATE_TYPE_BOOKING = "BOOKING";
    private static final String EVENT_TYPE_BOOKING_EXPIRED = "BOOKING_EXPIRED";

    private final BookingRepository bookingRepository;
    private final BookingItemRepository bookingItemRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final BookingProperties bookingProperties;
    private final OutboxTraceContextSupport outboxTraceContextSupport;
    private final ObjectProvider<ObservationRegistry> observationRegistryProvider;
    private final ObjectMapper objectMapper;

    @Transactional
    public int expireOverdueBookings() {
        ObservationRegistry registry = observationRegistryProvider.getIfAvailable();
        if (registry == null) {
            return expireOverdueBookingsInternal();
        }
        Integer expiredCount = Observation.createNotStarted("booking.expiry.sweep", registry)
                .observe(this::expireOverdueBookingsInternal);
        return expiredCount != null ? expiredCount : 0;
    }

    private int expireOverdueBookingsInternal() {
        Instant now = Instant.now();
        int batchSize = bookingProperties.expiry().batchSize();

        List<Booking> overdueBookings = bookingRepository.findExpiredPendingBookingsForUpdate(now, batchSize);
        if (overdueBookings.isEmpty()) {
            return 0;
        }

        List<UUID> bookingIds = overdueBookings.stream()
                .map(Booking::getId)
                .toList();
        Map<UUID, List<Long>> showtimeSeatIdsByBookingId = bookingItemRepository.findByBookingIdIn(bookingIds).stream()
                .collect(Collectors.groupingBy(
                        item -> item.getBooking().getId(),
                        Collectors.mapping(BookingItem::getShowtimeSeatId, Collectors.toList())
                ));

        List<OutboxEvent> outboxEvents = new ArrayList<>(overdueBookings.size());
        for (Booking booking : overdueBookings) {
            booking.setStatus(BookingStatus.EXPIRED);

            UUID eventId = UUID.randomUUID();
            List<Long> showtimeSeatIds = showtimeSeatIdsByBookingId.getOrDefault(booking.getId(), List.of());
            BookingExpiredEvent eventPayload = new BookingExpiredEvent(
                    eventId,
                    booking.getId(),
                    booking.getShowtimeId(),
                    booking.getUserId(),
                    showtimeSeatIds,
                    now
            );

            outboxEvents.add(OutboxEvent.builder()
                    .id(eventId)
                    .aggregateType(AGGREGATE_TYPE_BOOKING)
                    .aggregateId(booking.getId().toString())
                    .eventType(EVENT_TYPE_BOOKING_EXPIRED)
                    .payload(serializeEvent(eventPayload))
                    .status(OutboxStatus.NEW)
                    .traceparent(outboxTraceContextSupport.captureCurrentTraceparent())
                    .build());
        }

        bookingRepository.saveAll(overdueBookings);
        outboxEventRepository.saveAll(outboxEvents);

        log.info("Expired {} overdue PENDING bookings and recorded BOOKING_EXPIRED outbox events", overdueBookings.size());
        return overdueBookings.size();
    }

    private String serializeEvent(BookingExpiredEvent event) {
        try {
            return objectMapper.writeValueAsString(event);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize BookingExpiredEvent for booking " + event.bookingId(), ex);
        }
    }
}
