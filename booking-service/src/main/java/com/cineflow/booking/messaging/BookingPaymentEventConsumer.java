package com.cineflow.booking.messaging;

import com.cineflow.booking.service.BookingPaymentSagaService;
import com.cineflow.common.event.PaymentFailedEvent;
import com.cineflow.common.event.PaymentSucceededEvent;
import com.cineflow.common.event.SagaTopics;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class BookingPaymentEventConsumer {

    private final BookingPaymentSagaService bookingPaymentSagaService;
    private final ObjectMapper objectMapper;

    @KafkaListener(
            topics = SagaTopics.PAYMENT_SUCCEEDED,
            groupId = "${spring.kafka.consumer.group-id}"
    )
    public void onPaymentSucceeded(String payload) {
        PaymentSucceededEvent event;
        try {
            event = objectMapper.readValue(payload, PaymentSucceededEvent.class);
        } catch (JsonProcessingException ex) {
            log.error("Skipping malformed JSON on topic {}: {}", SagaTopics.PAYMENT_SUCCEEDED, payload, ex);
            return;
        }
        if (event == null) {
            log.error("Skipping null payload on topic {}", SagaTopics.PAYMENT_SUCCEEDED);
            return;
        }
        bookingPaymentSagaService.handlePaymentSucceeded(event);
    }

    @KafkaListener(
            topics = SagaTopics.PAYMENT_FAILED,
            groupId = "${spring.kafka.consumer.group-id}"
    )
    public void onPaymentFailed(String payload) {
        PaymentFailedEvent event;
        try {
            event = objectMapper.readValue(payload, PaymentFailedEvent.class);
        } catch (JsonProcessingException ex) {
            log.error("Skipping malformed JSON on topic {}: {}", SagaTopics.PAYMENT_FAILED, payload, ex);
            return;
        }
        if (event == null) {
            log.error("Skipping null payload on topic {}", SagaTopics.PAYMENT_FAILED);
            return;
        }
        bookingPaymentSagaService.handlePaymentFailed(event);
    }
}
