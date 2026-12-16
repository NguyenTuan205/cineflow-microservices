package com.cineflow.notification.messaging;

import com.cineflow.common.event.BookingCancelledEvent;
import com.cineflow.common.event.BookingConfirmedEvent;
import com.cineflow.common.event.PaymentRefundedEvent;
import com.cineflow.common.event.SagaTopics;
import com.cineflow.notification.service.NotificationService;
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
public class NotificationEventConsumer {

    private final NotificationService notificationService;
    private final ObjectMapper objectMapper;

    @KafkaListener(
            topics = SagaTopics.BOOKING_CONFIRMED,
            groupId = "${spring.kafka.consumer.group-id}"
    )
    public void onBookingConfirmed(String payload) {
        deserialize(payload, BookingConfirmedEvent.class, SagaTopics.BOOKING_CONFIRMED)
                .ifPresent(notificationService::handleBookingConfirmed);
    }

    @KafkaListener(
            topics = SagaTopics.BOOKING_CANCELLED,
            groupId = "${spring.kafka.consumer.group-id}"
    )
    public void onBookingCancelled(String payload) {
        deserialize(payload, BookingCancelledEvent.class, SagaTopics.BOOKING_CANCELLED)
                .ifPresent(notificationService::handleBookingCancelled);
    }

    @KafkaListener(
            topics = SagaTopics.PAYMENT_REFUNDED,
            groupId = "${spring.kafka.consumer.group-id}"
    )
    public void onPaymentRefunded(String payload) {
        deserialize(payload, PaymentRefundedEvent.class, SagaTopics.PAYMENT_REFUNDED)
                .ifPresent(notificationService::handlePaymentRefunded);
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
