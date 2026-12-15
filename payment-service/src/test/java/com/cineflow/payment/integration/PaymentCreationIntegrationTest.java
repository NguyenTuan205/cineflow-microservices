package com.cineflow.payment.integration;

import com.cineflow.common.error.ApiError;
import com.cineflow.common.event.PaymentFailedEvent;
import com.cineflow.common.event.PaymentSucceededEvent;
import com.cineflow.payment.dto.CreatePaymentRequest;
import com.cineflow.payment.dto.MockPaymentOutcome;
import com.cineflow.payment.dto.PaymentResponse;
import com.cineflow.payment.entity.OutboxEvent;
import com.cineflow.payment.entity.OutboxStatus;
import com.cineflow.payment.entity.PaymentStatus;
import com.cineflow.payment.repository.OutboxEventRepository;
import com.cineflow.payment.repository.PaymentRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.math.BigDecimal;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class PaymentCreationIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private PaymentRepository paymentRepository;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private ObjectMapper objectMapper;

    @BeforeEach
    void resetState() {
        outboxEventRepository.deleteAll();
        paymentRepository.deleteAll();
    }

    @Test
    void shouldCreateSuccessPaymentByDefaultAndPersistPaymentSucceededOutboxEvent() throws Exception {
        UUID bookingId = UUID.randomUUID();
        String idempotencyKey = "pay-success-" + UUID.randomUUID();
        // Passing a stale failureReason with default SUCCESS outcome must be normalized to null
        CreatePaymentRequest request = new CreatePaymentRequest(
                bookingId,
                new BigDecimal("180000.00"),
                null,
                "IGNORED_ON_SUCCESS"
        );

        ResponseEntity<PaymentResponse> response = postPayment("42", idempotencyKey, request, PaymentResponse.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        PaymentResponse body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.paymentId()).isNotNull();
        assertThat(body.bookingId()).isEqualTo(bookingId);
        assertThat(body.userId()).isEqualTo(42L);
        assertThat(body.idempotencyKey()).isEqualTo(idempotencyKey);
        assertThat(body.amount()).isEqualByComparingTo("180000.00");
        assertThat(body.status()).isEqualTo(PaymentStatus.SUCCESS);
        assertThat(body.failureReason()).isNull();
        assertThat(body.createdAt().getOffset()).isEqualTo(ZoneOffset.ofHours(7));
        assertThat(body.updatedAt().getOffset()).isEqualTo(ZoneOffset.ofHours(7));

        assertThat(paymentRepository.count()).isEqualTo(1);
        List<OutboxEvent> outboxEvents = outboxEventRepository.findAll();
        assertThat(outboxEvents).hasSize(1);

        OutboxEvent outboxEvent = outboxEvents.get(0);
        assertThat(outboxEvent.getAggregateType()).isEqualTo("PAYMENT");
        assertThat(outboxEvent.getAggregateId()).isEqualTo(body.paymentId().toString());
        assertThat(outboxEvent.getEventType()).isEqualTo("PAYMENT_SUCCEEDED");
        assertThat(outboxEvent.getStatus()).isEqualTo(OutboxStatus.NEW);

        PaymentSucceededEvent payload = objectMapper.readValue(outboxEvent.getPayload(), PaymentSucceededEvent.class);
        assertThat(payload.eventId()).isEqualTo(outboxEvent.getId());
        assertThat(payload.paymentId()).isEqualTo(body.paymentId());
        assertThat(payload.bookingId()).isEqualTo(bookingId);
        assertThat(payload.userId()).isEqualTo(42L);
        assertThat(payload.amount()).isEqualByComparingTo("180000.00");
        assertThat(payload.occurredAt()).isNotNull();
    }

    @Test
    void shouldCreateFailedPaymentWithDefaultAndCustomFailureReasonAndOutboxEvent() throws Exception {
        UUID firstBookingId = UUID.randomUUID();
        String firstKey = "pay-fail-default-" + UUID.randomUUID();
        CreatePaymentRequest defaultReasonRequest = new CreatePaymentRequest(
                firstBookingId,
                new BigDecimal("95000.00"),
                MockPaymentOutcome.FAILED,
                "   "
        );

        ResponseEntity<PaymentResponse> firstResponse = postPayment("7", firstKey, defaultReasonRequest, PaymentResponse.class);

        assertThat(firstResponse.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        PaymentResponse firstBody = firstResponse.getBody();
        assertThat(firstBody).isNotNull();
        assertThat(firstBody.status()).isEqualTo(PaymentStatus.FAILED);
        assertThat(firstBody.failureReason()).isEqualTo("MOCK_PAYMENT_DECLINED");

        UUID secondBookingId = UUID.randomUUID();
        String secondKey = "pay-fail-custom-" + UUID.randomUUID();
        CreatePaymentRequest customReasonRequest = new CreatePaymentRequest(
                secondBookingId,
                new BigDecimal("95000.00"),
                MockPaymentOutcome.FAILED,
                "INSUFFICIENT_FUNDS"
        );

        ResponseEntity<PaymentResponse> secondResponse = postPayment("7", secondKey, customReasonRequest, PaymentResponse.class);

        assertThat(secondResponse.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        PaymentResponse secondBody = secondResponse.getBody();
        assertThat(secondBody).isNotNull();
        assertThat(secondBody.status()).isEqualTo(PaymentStatus.FAILED);
        assertThat(secondBody.failureReason()).isEqualTo("INSUFFICIENT_FUNDS");

        UUID nullReasonBookingId = UUID.randomUUID();
        String nullReasonKey = "pay-fail-null-" + UUID.randomUUID();
        CreatePaymentRequest nullReasonRequest = new CreatePaymentRequest(
                nullReasonBookingId,
                new BigDecimal("95000.00"),
                MockPaymentOutcome.FAILED,
                null
        );

        ResponseEntity<PaymentResponse> nullReasonResponse = postPayment("7", nullReasonKey, nullReasonRequest, PaymentResponse.class);
        assertThat(nullReasonResponse.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        PaymentResponse nullReasonBody = nullReasonResponse.getBody();
        assertThat(nullReasonBody).isNotNull();
        assertThat(nullReasonBody.status()).isEqualTo(PaymentStatus.FAILED);
        assertThat(nullReasonBody.failureReason()).isEqualTo("MOCK_PAYMENT_DECLINED");

        assertThat(paymentRepository.count()).isEqualTo(3);
        List<OutboxEvent> outboxEvents = outboxEventRepository.findAll();
        assertThat(outboxEvents).hasSize(3);

        OutboxEvent defaultOutbox = outboxEvents.stream()
                .filter(e -> e.getAggregateId().equals(firstBody.paymentId().toString()))
                .findFirst()
                .orElseThrow();
        PaymentFailedEvent defaultPayload = objectMapper.readValue(defaultOutbox.getPayload(), PaymentFailedEvent.class);
        assertThat(defaultPayload.eventId()).isEqualTo(defaultOutbox.getId());
        assertThat(defaultPayload.failureReason()).isEqualTo("MOCK_PAYMENT_DECLINED");

        OutboxEvent secondOutbox = outboxEvents.stream()
                .filter(e -> e.getAggregateId().equals(secondBody.paymentId().toString()))
                .findFirst()
                .orElseThrow();
        assertThat(secondOutbox.getAggregateType()).isEqualTo("PAYMENT");
        assertThat(secondOutbox.getEventType()).isEqualTo("PAYMENT_FAILED");
        assertThat(secondOutbox.getStatus()).isEqualTo(OutboxStatus.NEW);

        PaymentFailedEvent payload = objectMapper.readValue(secondOutbox.getPayload(), PaymentFailedEvent.class);
        assertThat(payload.eventId()).isEqualTo(secondOutbox.getId());
        assertThat(payload.paymentId()).isEqualTo(secondBody.paymentId());
        assertThat(payload.bookingId()).isEqualTo(secondBookingId);
        assertThat(payload.userId()).isEqualTo(7L);
        assertThat(payload.amount()).isEqualByComparingTo("95000.00");
        assertThat(payload.failureReason()).isEqualTo("INSUFFICIENT_FUNDS");
        assertThat(payload.occurredAt()).isNotNull();
    }

    @Test
    void shouldReturn400WhenHeadersOrBodyAreInvalid() {
        CreatePaymentRequest validRequest = new CreatePaymentRequest(
                UUID.randomUUID(),
                new BigDecimal("100000.00"),
                MockPaymentOutcome.SUCCESS,
                null
        );

        // Missing X-User-Id
        ResponseEntity<ApiError> missingUser = postPayment(null, "key-1", validRequest, ApiError.class);
        assertThat(missingUser.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(missingUser.getBody()).isNotNull();
        assertThat(missingUser.getBody().status()).isEqualTo(400);

        // Non-positive X-User-Id
        ResponseEntity<ApiError> nonPositiveUser = postPayment("0", "key-2", validRequest, ApiError.class);
        assertThat(nonPositiveUser.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        // Missing Idempotency-Key
        ResponseEntity<ApiError> missingKey = postPayment("42", null, validRequest, ApiError.class);
        assertThat(missingKey.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        // Blank Idempotency-Key
        ResponseEntity<ApiError> blankKey = postPayment("42", "   ", validRequest, ApiError.class);
        assertThat(blankKey.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        // Too-long Idempotency-Key (> 100 chars)
        ResponseEntity<ApiError> tooLongKey = postPayment("42", "k".repeat(101), validRequest, ApiError.class);
        assertThat(tooLongKey.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        // Null bookingId
        CreatePaymentRequest nullBooking = new CreatePaymentRequest(null, new BigDecimal("100000.00"), null, null);
        ResponseEntity<ApiError> badBooking = postPayment("42", "key-3", nullBooking, ApiError.class);
        assertThat(badBooking.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        // Non-positive amount
        CreatePaymentRequest zeroAmount = new CreatePaymentRequest(UUID.randomUUID(), BigDecimal.ZERO, null, null);
        ResponseEntity<ApiError> badAmount = postPayment("42", "key-4", zeroAmount, ApiError.class);
        assertThat(badAmount.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        assertThat(paymentRepository.count()).isZero();
        assertThat(outboxEventRepository.count()).isZero();
    }

    private <T> ResponseEntity<T> postPayment(
            String userIdHeader,
            String idempotencyKeyHeader,
            CreatePaymentRequest request,
            Class<T> responseType
    ) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (userIdHeader != null) {
            headers.set("X-User-Id", userIdHeader);
        }
        if (idempotencyKeyHeader != null) {
            headers.set("Idempotency-Key", idempotencyKeyHeader);
        }
        return restTemplate.postForEntity("/api/v1/payments", new HttpEntity<>(request, headers), responseType);
    }
}
