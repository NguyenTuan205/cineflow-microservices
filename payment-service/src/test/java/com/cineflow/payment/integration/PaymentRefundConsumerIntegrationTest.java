package com.cineflow.payment.integration;

import com.cineflow.common.event.PaymentRefundRequestedEvent;
import com.cineflow.common.event.PaymentRefundedEvent;
import com.cineflow.common.event.SagaTopics;
import com.cineflow.payment.dto.CreatePaymentRequest;
import com.cineflow.payment.dto.MockPaymentOutcome;
import com.cineflow.payment.dto.PaymentResponse;
import com.cineflow.payment.entity.OutboxEvent;
import com.cineflow.payment.entity.OutboxStatus;
import com.cineflow.payment.entity.Payment;
import com.cineflow.payment.entity.PaymentStatus;
import com.cineflow.payment.messaging.PaymentOutboxRelayService;
import com.cineflow.payment.repository.OutboxEventRepository;
import com.cineflow.payment.repository.PaymentRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.kafka.core.KafkaTemplate;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;

class PaymentRefundConsumerIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private KafkaTemplate<String, String> kafkaTemplate;

    @Autowired
    private PaymentOutboxRelayService paymentOutboxRelayService;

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
    void shouldRefundSuccessPaymentAndRelayPaymentRefundedEvent() throws Exception {
        UUID bookingId = UUID.randomUUID();
        PaymentResponse created = createPayment("21", bookingId, new BigDecimal("200000.00"), MockPaymentOutcome.SUCCESS);
        paymentOutboxRelayService.relayPendingEvents();

        PaymentRefundRequestedEvent refundRequest = new PaymentRefundRequestedEvent(
                UUID.randomUUID(),
                created.paymentId(),
                bookingId,
                21L,
                new BigDecimal("200000.00"),
                "LATE_PAYMENT",
                Instant.now()
        );
        kafkaTemplate.send(
                SagaTopics.PAYMENT_REFUND_REQUESTED,
                bookingId.toString(),
                objectMapper.writeValueAsString(refundRequest)
        ).get(5, TimeUnit.SECONDS);

        awaitUntil(() -> paymentRepository.findById(created.paymentId())
                .map(p -> p.getStatus() == PaymentStatus.REFUNDED)
                .orElse(false), 10_000L);

        Payment refunded = paymentRepository.findById(created.paymentId()).orElseThrow();
        assertThat(refunded.getStatus()).isEqualTo(PaymentStatus.REFUNDED);

        List<OutboxEvent> pendingOutbox = outboxEventRepository.findAll().stream()
                .filter(e -> e.getStatus() == OutboxStatus.NEW)
                .toList();
        assertThat(pendingOutbox).hasSize(1);
        assertThat(pendingOutbox.get(0).getEventType()).isEqualTo("PAYMENT_REFUNDED");

        int relayed = paymentOutboxRelayService.relayPendingEvents();
        assertThat(relayed).isEqualTo(1);

        List<ConsumerRecord<String, String>> records = consumeRecords(SagaTopics.PAYMENT_REFUNDED, bookingId.toString());
        assertThat(records).hasSize(1);
        assertThat(records.get(0).key()).isEqualTo(bookingId.toString());

        PaymentRefundedEvent payload = objectMapper.readValue(records.get(0).value(), PaymentRefundedEvent.class);
        assertThat(payload.paymentId()).isEqualTo(created.paymentId());
        assertThat(payload.bookingId()).isEqualTo(bookingId);
        assertThat(payload.userId()).isEqualTo(21L);
        assertThat(payload.amount()).isEqualByComparingTo("200000.00");
        assertThat(payload.reason()).isEqualTo("LATE_PAYMENT");
        assertThat(payload.refundedAt()).isNotNull();
    }

    @Test
    void shouldIgnoreDuplicateRefundNonSuccessMissingAndMalformedMessagesWithoutStalling() throws Exception {
        // 1. Refund a SUCCESS payment first
        UUID firstBookingId = UUID.randomUUID();
        PaymentResponse first = createPayment("30", firstBookingId, new BigDecimal("120000.00"), MockPaymentOutcome.SUCCESS);
        // 2. Create a FAILED payment
        UUID failedBookingId = UUID.randomUUID();
        PaymentResponse failed = createPayment("31", failedBookingId, new BigDecimal("80000.00"), MockPaymentOutcome.FAILED);
        // 3. Create a sentinel SUCCESS payment to prove partition stays unstalled
        UUID sentinelBookingId = UUID.randomUUID();
        PaymentResponse sentinel = createPayment("32", sentinelBookingId, new BigDecimal("150000.00"), MockPaymentOutcome.SUCCESS);
        paymentOutboxRelayService.relayPendingEvents();

        PaymentRefundRequestedEvent firstRefund = new PaymentRefundRequestedEvent(
                UUID.randomUUID(), first.paymentId(), firstBookingId, 30L, new BigDecimal("120000.00"), "LATE_PAYMENT", Instant.now()
        );
        // First refund
        sendRefundRequest(firstBookingId.toString(), objectMapper.writeValueAsString(firstRefund));
        awaitUntil(() -> paymentRepository.findById(first.paymentId())
                .map(p -> p.getStatus() == PaymentStatus.REFUNDED)
                .orElse(false), 10_000L);

        // Duplicate refund for already-REFUNDED payment
        sendRefundRequest(firstBookingId.toString(), objectMapper.writeValueAsString(firstRefund));
        // Refund for FAILED payment
        PaymentRefundRequestedEvent failedRefund = new PaymentRefundRequestedEvent(
                UUID.randomUUID(), failed.paymentId(), failedBookingId, 31L, new BigDecimal("80000.00"), "LATE_PAYMENT", Instant.now()
        );
        sendRefundRequest(failedBookingId.toString(), objectMapper.writeValueAsString(failedRefund));
        // Refund for missing payment
        UUID missingBookingId = UUID.randomUUID();
        PaymentRefundRequestedEvent missingRefund = new PaymentRefundRequestedEvent(
                UUID.randomUUID(), UUID.randomUUID(), missingBookingId, 99L, new BigDecimal("50000.00"), "BOOKING_NOT_FOUND", Instant.now()
        );
        sendRefundRequest(missingBookingId.toString(), objectMapper.writeValueAsString(missingRefund));
        // Malformed JSON
        sendRefundRequest(sentinelBookingId.toString(), "{not-valid-json");
        // Sentinel valid refund right after malformed JSON
        PaymentRefundRequestedEvent sentinelRefund = new PaymentRefundRequestedEvent(
                UUID.randomUUID(), sentinel.paymentId(), sentinelBookingId, 32L, new BigDecimal("150000.00"), "PAYMENT_MISMATCH", Instant.now()
        );
        sendRefundRequest(sentinelBookingId.toString(), objectMapper.writeValueAsString(sentinelRefund));

        awaitUntil(() -> paymentRepository.findById(sentinel.paymentId())
                .map(p -> p.getStatus() == PaymentStatus.REFUNDED)
                .orElse(false), 10_000L);

        assertThat(paymentRepository.findById(first.paymentId()).orElseThrow().getStatus()).isEqualTo(PaymentStatus.REFUNDED);
        assertThat(paymentRepository.findById(failed.paymentId()).orElseThrow().getStatus()).isEqualTo(PaymentStatus.FAILED);
        assertThat(paymentRepository.findById(sentinel.paymentId()).orElseThrow().getStatus()).isEqualTo(PaymentStatus.REFUNDED);

        // Exactly 2 PAYMENT_REFUNDED outbox events (first + sentinel), none for duplicate/failed/missing
        List<OutboxEvent> refundedOutbox = outboxEventRepository.findAll().stream()
                .filter(e -> "PAYMENT_REFUNDED".equals(e.getEventType()))
                .toList();
        assertThat(refundedOutbox).hasSize(2);
    }

    private PaymentResponse createPayment(String userId, UUID bookingId, BigDecimal amount, MockPaymentOutcome outcome) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-User-Id", userId);
        headers.set("Idempotency-Key", "refund-test-" + UUID.randomUUID());
        ResponseEntity<PaymentResponse> resp = restTemplate.postForEntity(
                "/api/v1/payments",
                new HttpEntity<>(new CreatePaymentRequest(bookingId, amount, outcome, null), headers),
                PaymentResponse.class
        );
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(resp.getBody()).isNotNull();
        return resp.getBody();
    }

    private void sendRefundRequest(String key, String payload) throws Exception {
        kafkaTemplate.send(SagaTopics.PAYMENT_REFUND_REQUESTED, key, payload).get(5, TimeUnit.SECONDS);
    }

    private void awaitUntil(BooleanSupplier condition, long timeoutMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(100);
        }
        assertThat(condition.getAsBoolean()).as("Condition not met within %d ms", timeoutMs).isTrue();
    }

    private List<ConsumerRecord<String, String>> consumeRecords(String topic, String expectedKey) {
        Properties props = new Properties();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "test-payment-refund-" + UUID.randomUUID());
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());

        List<ConsumerRecord<String, String>> matched = new ArrayList<>();
        try (Consumer<String, String> consumer = new KafkaConsumer<>(props)) {
            consumer.subscribe(List.of(topic));
            long deadline = System.currentTimeMillis() + 10_000L;
            while (matched.isEmpty() && System.currentTimeMillis() < deadline) {
                ConsumerRecords<String, String> polled = consumer.poll(Duration.ofMillis(250));
                for (ConsumerRecord<String, String> record : polled) {
                    if (expectedKey.equals(record.key())) {
                        matched.add(record);
                    }
                }
            }
        }
        return matched;
    }
}
