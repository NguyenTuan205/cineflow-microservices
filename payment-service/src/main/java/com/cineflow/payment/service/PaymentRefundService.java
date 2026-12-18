package com.cineflow.payment.service;

import com.cineflow.common.event.NonRetryableEventException;
import com.cineflow.common.event.PaymentRefundRequestedEvent;
import com.cineflow.common.event.PaymentRefundedEvent;
import com.cineflow.payment.entity.OutboxEvent;
import com.cineflow.payment.entity.OutboxStatus;
import com.cineflow.payment.entity.Payment;
import com.cineflow.payment.entity.PaymentStatus;
import com.cineflow.payment.messaging.OutboxTraceContextSupport;
import com.cineflow.payment.repository.OutboxEventRepository;
import com.cineflow.payment.repository.PaymentRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentRefundService {

    private static final String AGGREGATE_TYPE_PAYMENT = "PAYMENT";
    private static final String EVENT_TYPE_PAYMENT_REFUNDED = "PAYMENT_REFUNDED";

    private final PaymentRepository paymentRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final OutboxTraceContextSupport outboxTraceContextSupport;
    private final ObjectMapper objectMapper;

    @Transactional
    public boolean processRefund(PaymentRefundRequestedEvent event) {
        if (event.paymentId() == null) {
            throw new NonRetryableEventException("Incomplete payment.refund_requested payload: missing paymentId");
        }

        Optional<Payment> optionalPayment = paymentRepository.findByIdForUpdate(event.paymentId());
        if (optionalPayment.isEmpty()) {
            log.warn("Ignoring payment.refund_requested for missing paymentId={} bookingId={}",
                    event.paymentId(), event.bookingId());
            return false;
        }

        Payment payment = optionalPayment.get();
        if (payment.getStatus() != PaymentStatus.SUCCESS) {
            log.info("Ignoring payment.refund_requested for paymentId={} in non-SUCCESS status={}",
                    payment.getId(), payment.getStatus());
            return false;
        }

        Instant refundedAt = Instant.now();
        payment.setStatus(PaymentStatus.REFUNDED);
        payment.setUpdatedAt(refundedAt);
        paymentRepository.save(payment);

        UUID outboxEventId = UUID.randomUUID();
        PaymentRefundedEvent refundedEvent = new PaymentRefundedEvent(
                outboxEventId,
                payment.getId(),
                payment.getBookingId(),
                payment.getUserId(),
                payment.getAmount(),
                event.reason(),
                refundedAt
        );

        OutboxEvent outboxEvent = OutboxEvent.builder()
                .id(outboxEventId)
                .aggregateType(AGGREGATE_TYPE_PAYMENT)
                .aggregateId(payment.getId().toString())
                .eventType(EVENT_TYPE_PAYMENT_REFUNDED)
                .payload(serializeEvent(refundedEvent))
                .status(OutboxStatus.NEW)
                .traceparent(outboxTraceContextSupport.captureCurrentTraceparent())
                .createdAt(refundedAt)
                .build();
        outboxEventRepository.save(outboxEvent);

        log.info("Refunded paymentId={} bookingId={} reason={}",
                payment.getId(), payment.getBookingId(), event.reason());
        return true;
    }

    private String serializeEvent(Object event) {
        try {
            return objectMapper.writeValueAsString(event);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize payment refunded event", ex);
        }
    }
}
