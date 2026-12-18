package com.cineflow.booking.service;

import com.cineflow.booking.entity.OutboxEvent;
import com.cineflow.booking.entity.OutboxStatus;
import com.cineflow.booking.messaging.OutboxTraceContextSupport;
import com.cineflow.booking.repository.OutboxEventRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class BookingOutboxWriter {

    private static final String AGGREGATE_TYPE_BOOKING = "BOOKING";

    private final OutboxEventRepository outboxEventRepository;
    private final OutboxTraceContextSupport outboxTraceContextSupport;
    private final ObjectMapper objectMapper;

    public OutboxEvent record(UUID eventId, UUID bookingId, String eventType, Object eventPayload, Instant createdAt) {
        OutboxEvent outboxEvent = OutboxEvent.builder()
                .id(eventId)
                .aggregateType(AGGREGATE_TYPE_BOOKING)
                .aggregateId(bookingId.toString())
                .eventType(eventType)
                .payload(serialize(eventPayload))
                .status(OutboxStatus.NEW)
                .traceparent(outboxTraceContextSupport.captureCurrentTraceparent())
                .createdAt(createdAt)
                .build();
        return outboxEventRepository.save(outboxEvent);
    }

    private String serialize(Object payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize booking outbox event", ex);
        }
    }
}
