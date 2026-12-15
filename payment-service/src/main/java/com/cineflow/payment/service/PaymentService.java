package com.cineflow.payment.service;

import com.cineflow.common.event.PaymentFailedEvent;
import com.cineflow.common.event.PaymentSucceededEvent;
import com.cineflow.payment.dto.CreatePaymentRequest;
import com.cineflow.payment.dto.MockPaymentOutcome;
import com.cineflow.payment.dto.PaymentResponse;
import com.cineflow.payment.entity.OutboxEvent;
import com.cineflow.payment.entity.OutboxStatus;
import com.cineflow.payment.entity.Payment;
import com.cineflow.payment.entity.PaymentStatus;
import com.cineflow.payment.exception.InvalidPaymentRequestException;
import com.cineflow.payment.repository.OutboxEventRepository;
import com.cineflow.payment.repository.PaymentRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentService {

    private static final int MAX_IDEMPOTENCY_KEY_LENGTH = 100;
    private static final String DEFAULT_FAILURE_REASON = "MOCK_PAYMENT_DECLINED";
    private static final String AGGREGATE_TYPE_PAYMENT = "PAYMENT";
    private static final String EVENT_TYPE_PAYMENT_SUCCEEDED = "PAYMENT_SUCCEEDED";
    private static final String EVENT_TYPE_PAYMENT_FAILED = "PAYMENT_FAILED";

    private final PaymentRepository paymentRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final PaymentRequestHashCalculator requestHashCalculator;
    private final ObjectMapper objectMapper;

    @Transactional
    public PaymentResponse createPayment(Long userId, String idempotencyKey, CreatePaymentRequest request) {
        validateUserId(userId);
        String normalizedKey = validateAndNormalizeIdempotencyKey(idempotencyKey);

        MockPaymentOutcome outcome = request.simulateOutcome() == null
                ? MockPaymentOutcome.SUCCESS
                : request.simulateOutcome();
        String normalizedFailureReason = normalizeFailureReason(outcome, request.failureReason());
        BigDecimal normalizedAmount = request.amount().setScale(2, RoundingMode.UNNECESSARY);
        String requestHash = requestHashCalculator.computeHash(
                userId,
                request.bookingId(),
                normalizedAmount,
                outcome,
                normalizedFailureReason
        );

        Instant now = Instant.now();
        UUID paymentId = UUID.randomUUID();
        PaymentStatus status = outcome == MockPaymentOutcome.SUCCESS
                ? PaymentStatus.SUCCESS
                : PaymentStatus.FAILED;

        Payment payment = Payment.builder()
                .id(paymentId)
                .bookingId(request.bookingId())
                .userId(userId)
                .idempotencyKey(normalizedKey)
                .requestHash(requestHash)
                .amount(normalizedAmount)
                .status(status)
                .failureReason(normalizedFailureReason)
                .createdAt(now)
                .updatedAt(now)
                .build();

        Payment savedPayment = paymentRepository.save(payment);
        OutboxEvent outboxEvent = buildOutboxEvent(savedPayment, now);
        outboxEventRepository.save(outboxEvent);

        log.info("Created mock payment {} for booking {} with status {} and outbox event {}",
                savedPayment.getId(), savedPayment.getBookingId(), savedPayment.getStatus(), outboxEvent.getEventType());
        return PaymentResponse.from(savedPayment);
    }

    private OutboxEvent buildOutboxEvent(Payment payment, Instant occurredAt) {
        UUID eventId = UUID.randomUUID();
        String eventType;
        Object eventPayload;

        if (payment.getStatus() == PaymentStatus.SUCCESS) {
            eventType = EVENT_TYPE_PAYMENT_SUCCEEDED;
            eventPayload = new PaymentSucceededEvent(
                    eventId,
                    payment.getId(),
                    payment.getBookingId(),
                    payment.getUserId(),
                    payment.getAmount(),
                    occurredAt
            );
        } else {
            eventType = EVENT_TYPE_PAYMENT_FAILED;
            eventPayload = new PaymentFailedEvent(
                    eventId,
                    payment.getId(),
                    payment.getBookingId(),
                    payment.getUserId(),
                    payment.getAmount(),
                    payment.getFailureReason(),
                    occurredAt
            );
        }

        return OutboxEvent.builder()
                .id(eventId)
                .aggregateType(AGGREGATE_TYPE_PAYMENT)
                .aggregateId(payment.getId().toString())
                .eventType(eventType)
                .payload(serializeEvent(eventPayload, payment.getId()))
                .status(OutboxStatus.NEW)
                .createdAt(occurredAt)
                .build();
    }

    private String serializeEvent(Object eventPayload, UUID paymentId) {
        try {
            return objectMapper.writeValueAsString(eventPayload);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize payment outbox event for payment " + paymentId, ex);
        }
    }

    private void validateUserId(Long userId) {
        if (userId == null || userId <= 0) {
            throw new InvalidPaymentRequestException("Header 'X-User-Id' must be a positive number");
        }
    }

    private String validateAndNormalizeIdempotencyKey(String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new InvalidPaymentRequestException("Header 'Idempotency-Key' must not be blank");
        }
        String trimmed = idempotencyKey.trim();
        if (trimmed.length() > MAX_IDEMPOTENCY_KEY_LENGTH) {
            throw new InvalidPaymentRequestException("Header 'Idempotency-Key' must be at most 100 characters");
        }
        return trimmed;
    }

    private String normalizeFailureReason(MockPaymentOutcome outcome, String rawFailureReason) {
        if (outcome == MockPaymentOutcome.SUCCESS) {
            return null;
        }
        if (rawFailureReason == null || rawFailureReason.isBlank()) {
            return DEFAULT_FAILURE_REASON;
        }
        return rawFailureReason.trim();
    }
}
