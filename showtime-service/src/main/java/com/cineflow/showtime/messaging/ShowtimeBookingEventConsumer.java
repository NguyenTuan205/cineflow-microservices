package com.cineflow.showtime.messaging;

import com.cineflow.common.event.BookingCancelledEvent;
import com.cineflow.common.event.BookingConfirmedEvent;
import com.cineflow.common.event.BookingExpiredEvent;
import com.cineflow.common.event.SagaTopics;
import com.cineflow.showtime.service.ShowtimeSeatSagaService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.util.Optional;

@Slf4j
@Component
@RequiredArgsConstructor
public class ShowtimeBookingEventConsumer {

    private final ShowtimeSeatSagaService showtimeSeatSagaService;
    private final ObjectMapper objectMapper;

    @KafkaListener(
            topics = SagaTopics.BOOKING_CONFIRMED,
            groupId = "${spring.kafka.consumer.group-id}"
    )
    public void onBookingConfirmed(String payload) {
        deserialize(payload, BookingConfirmedEvent.class, SagaTopics.BOOKING_CONFIRMED)
                .ifPresent(showtimeSeatSagaService::confirmSeats);
    }

    @KafkaListener(
            topics = SagaTopics.BOOKING_EXPIRED,
            groupId = "${spring.kafka.consumer.group-id}"
    )
    public void onBookingExpired(String payload) {
        deserialize(payload, BookingExpiredEvent.class, SagaTopics.BOOKING_EXPIRED)
                .ifPresent(event -> showtimeSeatSagaService.releaseSeats(
                        event.showtimeId(),
                        event.bookingId(),
                        event.showtimeSeatIds(),
                        "EXPIRED"
                ));
    }

    @KafkaListener(
            topics = SagaTopics.BOOKING_CANCELLED,
            groupId = "${spring.kafka.consumer.group-id}"
    )
    public void onBookingCancelled(String payload) {
        deserialize(payload, BookingCancelledEvent.class, SagaTopics.BOOKING_CANCELLED)
                .ifPresent(event -> showtimeSeatSagaService.releaseSeats(
                        event.showtimeId(),
                        event.bookingId(),
                        event.showtimeSeatIds(),
                        event.reason()
                ));
    }

    private <T> Optional<T> deserialize(String payload, Class<T> targetType, String topic) {
        if (payload == null) {
            log.error("Skipping null payload on topic {}", topic);
            return Optional.empty();
        }
        try {
            T event = objectMapper.readValue(payload, targetType);
            if (event == null) {
                log.error("Skipping null payload on topic {}", topic);
                return Optional.empty();
            }
            return Optional.of(event);
        } catch (JsonProcessingException ex) {
            log.error("Skipping malformed JSON on topic {}: {}", topic, payload, ex);
            return Optional.empty();
        }
    }
}
