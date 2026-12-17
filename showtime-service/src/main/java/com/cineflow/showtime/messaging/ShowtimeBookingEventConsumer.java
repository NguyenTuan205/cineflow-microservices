package com.cineflow.showtime.messaging;

import com.cineflow.common.event.BookingCancelledEvent;
import com.cineflow.common.event.BookingConfirmedEvent;
import com.cineflow.common.event.BookingExpiredEvent;
import com.cineflow.common.event.NonRetryableEventException;
import com.cineflow.common.event.SagaTopics;
import com.cineflow.showtime.service.ShowtimeSeatSagaService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class ShowtimeBookingEventConsumer {

    private final ShowtimeSeatSagaService showtimeSeatSagaService;
    private final ObjectMapper objectMapper;

    @KafkaListener(
            topics = SagaTopics.BOOKING_CONFIRMED,
            groupId = "${spring.kafka.consumer.group-id}"
    )
    public void onBookingConfirmed(@Payload(required = false) String payload) {
        BookingConfirmedEvent event = deserialize(payload, BookingConfirmedEvent.class, SagaTopics.BOOKING_CONFIRMED);
        showtimeSeatSagaService.confirmSeats(event);
    }

    @KafkaListener(
            topics = SagaTopics.BOOKING_EXPIRED,
            groupId = "${spring.kafka.consumer.group-id}"
    )
    public void onBookingExpired(@Payload(required = false) String payload) {
        BookingExpiredEvent event = deserialize(payload, BookingExpiredEvent.class, SagaTopics.BOOKING_EXPIRED);
        showtimeSeatSagaService.releaseSeats(
                event.showtimeId(),
                event.bookingId(),
                event.showtimeSeatIds(),
                "EXPIRED"
        );
    }

    @KafkaListener(
            topics = SagaTopics.BOOKING_CANCELLED,
            groupId = "${spring.kafka.consumer.group-id}"
    )
    public void onBookingCancelled(@Payload(required = false) String payload) {
        BookingCancelledEvent event = deserialize(payload, BookingCancelledEvent.class, SagaTopics.BOOKING_CANCELLED);
        showtimeSeatSagaService.releaseSeats(
                event.showtimeId(),
                event.bookingId(),
                event.showtimeSeatIds(),
                event.reason()
        );
    }

    private <T> T deserialize(String payload, Class<T> targetType, String topic) {
        if (payload == null) {
            throw new NonRetryableEventException("Null payload on topic " + topic);
        }
        try {
            T event = objectMapper.readValue(payload, targetType);
            if (event == null) {
                throw new NonRetryableEventException("Null deserialized event on topic " + topic);
            }
            return event;
        } catch (JsonProcessingException ex) {
            throw new NonRetryableEventException("Malformed JSON on topic " + topic, ex);
        }
    }
}
