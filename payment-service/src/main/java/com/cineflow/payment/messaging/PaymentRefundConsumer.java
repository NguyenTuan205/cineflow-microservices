package com.cineflow.payment.messaging;

import com.cineflow.common.event.PaymentRefundRequestedEvent;
import com.cineflow.common.event.SagaTopics;
import com.cineflow.payment.service.PaymentRefundService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class PaymentRefundConsumer {

    private final PaymentRefundService paymentRefundService;
    private final ObjectMapper objectMapper;

    @KafkaListener(
            topics = SagaTopics.PAYMENT_REFUND_REQUESTED,
            groupId = "${spring.kafka.consumer.group-id}"
    )
    public void onRefundRequested(String payload) {
        PaymentRefundRequestedEvent event;
        try {
            event = objectMapper.readValue(payload, PaymentRefundRequestedEvent.class);
        } catch (JsonProcessingException ex) {
            log.error("Skipping malformed JSON on topic {}: {}", SagaTopics.PAYMENT_REFUND_REQUESTED, payload, ex);
            return;
        }
        if (event == null) {
            log.error("Skipping null payload on topic {}", SagaTopics.PAYMENT_REFUND_REQUESTED);
            return;
        }
        paymentRefundService.processRefund(event);
    }
}
