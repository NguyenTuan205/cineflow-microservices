package com.cineflow.payment.messaging;

import com.cineflow.common.event.NonRetryableEventException;
import com.cineflow.common.event.PaymentRefundRequestedEvent;
import com.cineflow.common.event.SagaTopics;
import com.cineflow.payment.service.PaymentRefundService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class PaymentRefundConsumer {

    private final PaymentRefundService paymentRefundService;
    private final ObjectMapper objectMapper;

    @KafkaListener(
            topics = SagaTopics.PAYMENT_REFUND_REQUESTED,
            groupId = "${spring.kafka.consumer.group-id}"
    )
    public void onRefundRequested(@Payload(required = false) String payload) {
        if (payload == null) {
            throw new NonRetryableEventException("Null payload on topic " + SagaTopics.PAYMENT_REFUND_REQUESTED);
        }
        PaymentRefundRequestedEvent event;
        try {
            event = objectMapper.readValue(payload, PaymentRefundRequestedEvent.class);
        } catch (JsonProcessingException ex) {
            throw new NonRetryableEventException("Malformed JSON on topic " + SagaTopics.PAYMENT_REFUND_REQUESTED, ex);
        }
        if (event == null) {
            throw new NonRetryableEventException("Null deserialized event on topic " + SagaTopics.PAYMENT_REFUND_REQUESTED);
        }
        paymentRefundService.processRefund(event);
    }
}
