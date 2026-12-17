package com.cineflow.booking.messaging;

import com.cineflow.booking.service.BookingPaymentSagaService;
import com.cineflow.common.event.NonRetryableEventException;
import com.cineflow.common.event.PaymentFailedEvent;
import com.cineflow.common.event.PaymentSucceededEvent;
import com.cineflow.common.event.SagaTopics;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class BookingPaymentEventConsumer {

    private final BookingPaymentSagaService bookingPaymentSagaService;
    private final ObjectMapper objectMapper;

    @KafkaListener(
            topics = SagaTopics.PAYMENT_SUCCEEDED,
            groupId = "${spring.kafka.consumer.group-id}"
    )
    public void onPaymentSucceeded(@Payload(required = false) String payload) {
        PaymentSucceededEvent event = deserialize(payload, PaymentSucceededEvent.class, SagaTopics.PAYMENT_SUCCEEDED);
        bookingPaymentSagaService.handlePaymentSucceeded(event);
    }

    @KafkaListener(
            topics = SagaTopics.PAYMENT_FAILED,
            groupId = "${spring.kafka.consumer.group-id}"
    )
    public void onPaymentFailed(@Payload(required = false) String payload) {
        PaymentFailedEvent event = deserialize(payload, PaymentFailedEvent.class, SagaTopics.PAYMENT_FAILED);
        bookingPaymentSagaService.handlePaymentFailed(event);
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
