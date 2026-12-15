package com.cineflow.payment.integration;

import com.cineflow.common.error.ApiError;
import com.cineflow.payment.dto.CreatePaymentRequest;
import com.cineflow.payment.dto.MockPaymentOutcome;
import com.cineflow.payment.dto.PaymentResponse;
import com.cineflow.payment.entity.PaymentStatus;
import com.cineflow.payment.repository.OutboxEventRepository;
import com.cineflow.payment.repository.PaymentRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class PaymentReadIntegrationTest extends AbstractIntegrationTest {

    private static final ParameterizedTypeReference<List<PaymentResponse>> PAYMENT_LIST_TYPE =
            new ParameterizedTypeReference<>() {
            };

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private PaymentRepository paymentRepository;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @BeforeEach
    void resetState() {
        outboxEventRepository.deleteAll();
        paymentRepository.deleteAll();
    }

    @Test
    void shouldReturnPaymentDetailsForOwnerAndEnforce403And404() {
        UUID bookingId = UUID.randomUUID();
        PaymentResponse created = createPayment(
                "42",
                "read-single-" + UUID.randomUUID(),
                new CreatePaymentRequest(bookingId, new BigDecimal("140000.00"), MockPaymentOutcome.SUCCESS, null)
        );

        ResponseEntity<PaymentResponse> ownerResponse = getPaymentById("42", created.paymentId(), PaymentResponse.class);
        assertThat(ownerResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(ownerResponse.getBody()).isNotNull();
        assertThat(ownerResponse.getBody().paymentId()).isEqualTo(created.paymentId());
        assertThat(ownerResponse.getBody().bookingId()).isEqualTo(bookingId);
        assertThat(ownerResponse.getBody().userId()).isEqualTo(42L);
        assertThat(ownerResponse.getBody().status()).isEqualTo(PaymentStatus.SUCCESS);

        ResponseEntity<ApiError> otherUserResponse = getPaymentById("99", created.paymentId(), ApiError.class);
        assertThat(otherUserResponse.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(otherUserResponse.getBody()).isNotNull();
        assertThat(otherUserResponse.getBody().status()).isEqualTo(403);

        ResponseEntity<ApiError> notFoundResponse = getPaymentById("42", UUID.randomUUID(), ApiError.class);
        assertThat(notFoundResponse.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(notFoundResponse.getBody()).isNotNull();
        assertThat(notFoundResponse.getBody().status()).isEqualTo(404);

        ResponseEntity<ApiError> invalidUserResponse = getPaymentById("0", created.paymentId(), ApiError.class);
        assertThat(invalidUserResponse.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void shouldListBookingPaymentsOrderedByCreatedAtDescAndIsolateOtherUsers() {
        UUID bookingId = UUID.randomUUID();
        UUID otherBookingId = UUID.randomUUID();

        PaymentResponse failedAttempt = createPayment(
                "42",
                "read-list-1-" + UUID.randomUUID(),
                new CreatePaymentRequest(bookingId, new BigDecimal("180000.00"), MockPaymentOutcome.FAILED, "CARD_DECLINED")
        );
        PaymentResponse succeededAttempt = createPayment(
                "42",
                "read-list-2-" + UUID.randomUUID(),
                new CreatePaymentRequest(bookingId, new BigDecimal("180000.00"), MockPaymentOutcome.SUCCESS, null)
        );
        // Payment for another booking by the same user must not appear in bookingId filter
        createPayment(
                "42",
                "read-list-other-" + UUID.randomUUID(),
                new CreatePaymentRequest(otherBookingId, new BigDecimal("90000.00"), MockPaymentOutcome.SUCCESS, null)
        );

        ResponseEntity<List<PaymentResponse>> ownerList = listPaymentsByBooking("42", bookingId);
        assertThat(ownerList.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(ownerList.getBody()).isNotNull();
        assertThat(ownerList.getBody()).hasSize(2);
        assertThat(ownerList.getBody().get(0).paymentId()).isEqualTo(succeededAttempt.paymentId());
        assertThat(ownerList.getBody().get(0).status()).isEqualTo(PaymentStatus.SUCCESS);
        assertThat(ownerList.getBody().get(1).paymentId()).isEqualTo(failedAttempt.paymentId());
        assertThat(ownerList.getBody().get(1).status()).isEqualTo(PaymentStatus.FAILED);

        // Another user querying the same bookingId receives an empty list
        ResponseEntity<List<PaymentResponse>> otherUserList = listPaymentsByBooking("99", bookingId);
        assertThat(otherUserList.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(otherUserList.getBody()).isNotNull().isEmpty();

        // Unknown bookingId receives an empty list
        ResponseEntity<List<PaymentResponse>> emptyBookingList = listPaymentsByBooking("42", UUID.randomUUID());
        assertThat(emptyBookingList.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(emptyBookingList.getBody()).isNotNull().isEmpty();

        // Missing bookingId query parameter returns 400 Bad Request
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-User-Id", "42");
        ResponseEntity<ApiError> missingParam = restTemplate.exchange(
                "/api/v1/payments",
                HttpMethod.GET,
                new HttpEntity<>(headers),
                ApiError.class
        );
        assertThat(missingParam.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    private PaymentResponse createPayment(String userId, String idempotencyKey, CreatePaymentRequest request) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-User-Id", userId);
        headers.set("Idempotency-Key", idempotencyKey);
        ResponseEntity<PaymentResponse> response = restTemplate.postForEntity(
                "/api/v1/payments",
                new HttpEntity<>(request, headers),
                PaymentResponse.class
        );
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getBody()).isNotNull();
        return response.getBody();
    }

    private <T> ResponseEntity<T> getPaymentById(String userId, UUID paymentId, Class<T> responseType) {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-User-Id", userId);
        return restTemplate.exchange(
                "/api/v1/payments/{paymentId}",
                HttpMethod.GET,
                new HttpEntity<>(headers),
                responseType,
                paymentId
        );
    }

    private ResponseEntity<List<PaymentResponse>> listPaymentsByBooking(String userId, UUID bookingId) {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-User-Id", userId);
        return restTemplate.exchange(
                "/api/v1/payments?bookingId={bookingId}",
                HttpMethod.GET,
                new HttpEntity<>(headers),
                PAYMENT_LIST_TYPE,
                bookingId
        );
    }
}
