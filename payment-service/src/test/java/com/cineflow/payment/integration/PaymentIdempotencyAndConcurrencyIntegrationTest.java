package com.cineflow.payment.integration;

import com.cineflow.common.error.ApiError;
import com.cineflow.payment.dto.CreatePaymentRequest;
import com.cineflow.payment.dto.MockPaymentOutcome;
import com.cineflow.payment.dto.PaymentResponse;
import com.cineflow.payment.entity.Payment;
import com.cineflow.payment.entity.PaymentStatus;
import com.cineflow.payment.repository.OutboxEventRepository;
import com.cineflow.payment.repository.PaymentRepository;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

class PaymentIdempotencyAndConcurrencyIntegrationTest extends AbstractIntegrationTest {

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
    void shouldReplayExistingPaymentWith200WhenIdempotencyKeyAndPayloadMatch() {
        UUID bookingId = UUID.randomUUID();
        String key = "idem-replay-" + UUID.randomUUID();

        CreatePaymentRequest firstReq = new CreatePaymentRequest(
                bookingId,
                new BigDecimal("180000.00"),
                MockPaymentOutcome.SUCCESS,
                null
        );
        ResponseEntity<PaymentResponse> first = postPayment("42", key, firstReq, PaymentResponse.class);
        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(first.getBody()).isNotNull();

        // Numerically equivalent amount (180000.0 vs 180000.00) and default null simulateOutcome -> same canonical hash
        CreatePaymentRequest replayReq = new CreatePaymentRequest(
                bookingId,
                new BigDecimal("180000.0"),
                null,
                "IGNORED_ON_SUCCESS"
        );
        ResponseEntity<PaymentResponse> replay = postPayment("42", key, replayReq, PaymentResponse.class);
        assertThat(replay.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(replay.getBody()).isNotNull();
        assertThat(replay.getBody().paymentId()).isEqualTo(first.getBody().paymentId());
        assertThat(replay.getBody().status()).isEqualTo(PaymentStatus.SUCCESS);

        assertThat(paymentRepository.count()).isEqualTo(1);
        assertThat(outboxEventRepository.count()).isEqualTo(1);
    }

    @Test
    void shouldReturn422WhenIdempotencyKeyReusedWithDifferentPayloadOrDifferentUser() {
        UUID bookingId = UUID.randomUUID();
        String key = "idem-mismatch-" + UUID.randomUUID();

        CreatePaymentRequest original = new CreatePaymentRequest(
                bookingId,
                new BigDecimal("120000.00"),
                MockPaymentOutcome.SUCCESS,
                null
        );
        ResponseEntity<PaymentResponse> created = postPayment("42", key, original, PaymentResponse.class);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);

        // Different bookingId
        ResponseEntity<ApiError> diffBooking = postPayment(
                "42", key,
                new CreatePaymentRequest(UUID.randomUUID(), new BigDecimal("120000.00"), MockPaymentOutcome.SUCCESS, null),
                ApiError.class
        );
        assertThat(diffBooking.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(diffBooking.getBody()).isNotNull();
        assertThat(diffBooking.getBody().status()).isEqualTo(422);

        // Different amount
        ResponseEntity<ApiError> diffAmount = postPayment(
                "42", key,
                new CreatePaymentRequest(bookingId, new BigDecimal("130000.00"), MockPaymentOutcome.SUCCESS, null),
                ApiError.class
        );
        assertThat(diffAmount.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        // Different simulateOutcome
        ResponseEntity<ApiError> diffOutcome = postPayment(
                "42", key,
                new CreatePaymentRequest(bookingId, new BigDecimal("120000.00"), MockPaymentOutcome.FAILED, null),
                ApiError.class
        );
        assertThat(diffOutcome.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        // Different userId (must not leak User 42's payment to User 99)
        ResponseEntity<ApiError> diffUser = postPayment("99", key, original, ApiError.class);
        assertThat(diffUser.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        // Different failureReason on a FAILED payment key
        UUID failedBookingId = UUID.randomUUID();
        String failedKey = "idem-fail-mismatch-" + UUID.randomUUID();
        ResponseEntity<PaymentResponse> createdFailed = postPayment(
                "42", failedKey,
                new CreatePaymentRequest(failedBookingId, new BigDecimal("120000.00"), MockPaymentOutcome.FAILED, "CARD_DECLINED"),
                PaymentResponse.class
        );
        assertThat(createdFailed.getStatusCode()).isEqualTo(HttpStatus.CREATED);

        ResponseEntity<ApiError> diffReason = postPayment(
                "42", failedKey,
                new CreatePaymentRequest(failedBookingId, new BigDecimal("120000.00"), MockPaymentOutcome.FAILED, "INSUFFICIENT_FUNDS"),
                ApiError.class
        );
        assertThat(diffReason.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        assertThat(paymentRepository.count()).isEqualTo(2);
        assertThat(outboxEventRepository.count()).isEqualTo(2);
    }

    @Test
    void shouldAllowRetryWithNewIdempotencyKeyAfterFailedPayment() {
        UUID bookingId = UUID.randomUUID();

        ResponseEntity<PaymentResponse> failed = postPayment(
                "42",
                "retry-fail-" + UUID.randomUUID(),
                new CreatePaymentRequest(bookingId, new BigDecimal("95000.00"), MockPaymentOutcome.FAILED, "CARD_DECLINED"),
                PaymentResponse.class
        );
        assertThat(failed.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(failed.getBody()).isNotNull();
        assertThat(failed.getBody().status()).isEqualTo(PaymentStatus.FAILED);

        ResponseEntity<PaymentResponse> succeeded = postPayment(
                "42",
                "retry-success-" + UUID.randomUUID(),
                new CreatePaymentRequest(bookingId, new BigDecimal("95000.00"), MockPaymentOutcome.SUCCESS, null),
                PaymentResponse.class
        );
        assertThat(succeeded.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(succeeded.getBody()).isNotNull();
        assertThat(succeeded.getBody().status()).isEqualTo(PaymentStatus.SUCCESS);
        assertThat(succeeded.getBody().paymentId()).isNotEqualTo(failed.getBody().paymentId());

        assertThat(paymentRepository.count()).isEqualTo(2);
        assertThat(outboxEventRepository.count()).isEqualTo(2);
    }

    @Test
    void shouldReturn409WhenBookingAlreadyHasSuccessOrRefundedPaymentWithDifferentKey() {
        UUID settledBookingId = UUID.randomUUID();
        ResponseEntity<PaymentResponse> first = postPayment(
                "42",
                "settled-1-" + UUID.randomUUID(),
                new CreatePaymentRequest(settledBookingId, new BigDecimal("150000.00"), MockPaymentOutcome.SUCCESS, null),
                PaymentResponse.class
        );
        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.CREATED);

        ResponseEntity<ApiError> secondAttempt = postPayment(
                "42",
                "settled-2-" + UUID.randomUUID(),
                new CreatePaymentRequest(settledBookingId, new BigDecimal("150000.00"), MockPaymentOutcome.SUCCESS, null),
                ApiError.class
        );
        assertThat(secondAttempt.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(secondAttempt.getBody()).isNotNull();
        assertThat(secondAttempt.getBody().status()).isEqualTo(409);

        // Transition existing payment to REFUNDED and verify a fresh key is still rejected with 409 Conflict
        Payment existing = paymentRepository.findById(first.getBody().paymentId()).orElseThrow();
        existing.setStatus(PaymentStatus.REFUNDED);
        paymentRepository.save(existing);

        ResponseEntity<ApiError> afterRefundAttempt = postPayment(
                "42",
                "settled-3-" + UUID.randomUUID(),
                new CreatePaymentRequest(settledBookingId, new BigDecimal("150000.00"), MockPaymentOutcome.SUCCESS, null),
                ApiError.class
        );
        assertThat(afterRefundAttempt.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        assertThat(paymentRepository.count()).isEqualTo(1);
        assertThat(outboxEventRepository.count()).isEqualTo(1);
    }

    @Test
    void shouldHandle20ConcurrentRequestsWithSameIdempotencyKeyWithoutDuplicates() throws Exception {
        int threads = 20;
        UUID bookingId = UUID.randomUUID();
        String sharedKey = "concurrent-same-key-" + UUID.randomUUID();
        CreatePaymentRequest request = new CreatePaymentRequest(
                bookingId,
                new BigDecimal("200000.00"),
                MockPaymentOutcome.SUCCESS,
                null
        );

        List<ResponseEntity<PaymentResponse>> responses = runConcurrently(threads, i ->
                postPayment("42", sharedKey, request, PaymentResponse.class)
        );

        long createdCount = responses.stream().filter(r -> r.getStatusCode() == HttpStatus.CREATED).count();
        long replayedCount = responses.stream().filter(r -> r.getStatusCode() == HttpStatus.OK).count();
        Set<UUID> paymentIds = responses.stream()
                .map(r -> r.getBody().paymentId())
                .collect(Collectors.toSet());

        assertThat(createdCount).isEqualTo(1);
        assertThat(replayedCount).isEqualTo(threads - 1);
        assertThat(paymentIds).hasSize(1);
        assertThat(paymentRepository.count()).isEqualTo(1);
        assertThat(outboxEventRepository.count()).isEqualTo(1);
    }

    @Test
    void shouldHandle20ConcurrentRequestsWithDistinctKeysForSameBookingWithoutDuplicatePayment() throws Exception {
        int threads = 20;
        UUID sharedBookingId = UUID.randomUUID();

        List<ResponseEntity<String>> responses = runConcurrently(threads, i ->
                postPayment(
                        "42",
                        "concurrent-booking-" + i + "-" + UUID.randomUUID(),
                        new CreatePaymentRequest(sharedBookingId, new BigDecimal("200000.00"), MockPaymentOutcome.SUCCESS, null),
                        String.class
                )
        );

        long createdCount = responses.stream().filter(r -> r.getStatusCode() == HttpStatus.CREATED).count();
        long conflictCount = responses.stream().filter(r -> r.getStatusCode() == HttpStatus.CONFLICT).count();

        assertThat(createdCount).isEqualTo(1);
        assertThat(conflictCount).isEqualTo(threads - 1);
        assertThat(paymentRepository.count()).isEqualTo(1);
        assertThat(outboxEventRepository.count()).isEqualTo(1);
    }

    private <T> List<T> runConcurrently(int threads, IntTask<T> task) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<T>> futures = new ArrayList<>(threads);
        try {
            for (int i = 0; i < threads; i++) {
                final int index = i;
                Callable<T> callable = () -> {
                    ready.countDown();
                    start.await(10, TimeUnit.SECONDS);
                    return task.run(index);
                };
                futures.add(executor.submit(callable));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            List<T> results = new ArrayList<>(threads);
            for (Future<T> future : futures) {
                results.add(future.get(30, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            executor.shutdownNow();
        }
    }

    @FunctionalInterface
    private interface IntTask<T> {
        T run(int index);
    }

    private <T> ResponseEntity<T> postPayment(
            String userIdHeader,
            String idempotencyKeyHeader,
            CreatePaymentRequest request,
            Class<T> responseType
    ) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-User-Id", userIdHeader);
        headers.set("Idempotency-Key", idempotencyKeyHeader);
        return restTemplate.postForEntity("/api/v1/payments", new HttpEntity<>(request, headers), responseType);
    }
}
