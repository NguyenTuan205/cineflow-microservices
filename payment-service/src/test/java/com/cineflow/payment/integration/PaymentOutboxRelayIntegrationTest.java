package com.cineflow.payment.integration;

import com.cineflow.common.event.PaymentFailedEvent;
import com.cineflow.common.event.PaymentSucceededEvent;
import com.cineflow.common.event.SagaTopics;
import com.cineflow.payment.dto.CreatePaymentRequest;
import com.cineflow.payment.dto.MockPaymentOutcome;
import com.cineflow.payment.dto.PaymentResponse;
import com.cineflow.payment.entity.OutboxEvent;
import com.cineflow.payment.entity.OutboxStatus;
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

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class PaymentOutboxRelayIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private TestRestTemplate restTemplate;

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
    void shouldPublishPaymentOutboxEventsToKafkaKeyedByBookingIdAndMarkSent() throws Exception {
        UUID successBookingId = UUID.randomUUID();
        UUID failedBookingId = UUID.randomUUID();

        ResponseEntity<PaymentResponse> successResp = postPayment(
                "10",
                "relay-success-" + UUID.randomUUID(),
                new CreatePaymentRequest(successBookingId, new BigDecimal("150000.00"), MockPaymentOutcome.SUCCESS, null)
        );
        ResponseEntity<PaymentResponse> failedResp = postPayment(
                "11",
                "relay-failed-" + UUID.randomUUID(),
                new CreatePaymentRequest(failedBookingId, new BigDecimal("95000.00"), MockPaymentOutcome.FAILED, "CARD_DECLINED")
        );

        assertThat(successResp.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(failedResp.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(outboxEventRepository.findAll())
                .hasSize(2)
                .allMatch(event -> event.getStatus() == OutboxStatus.NEW);

        int published = paymentOutboxRelayService.relayPendingEvents();
        assertThat(published).isEqualTo(2);

        List<OutboxEvent> updatedEvents = outboxEventRepository.findAll();
        assertThat(updatedEvents)
                .hasSize(2)
                .allMatch(event -> event.getStatus() == OutboxStatus.SENT);

        // Second relay call should find nothing left to publish
        assertThat(paymentOutboxRelayService.relayPendingEvents()).isZero();

        List<ConsumerRecord<String, String>> records = consumeRecords(
                List.of(SagaTopics.PAYMENT_SUCCEEDED, SagaTopics.PAYMENT_FAILED),
                2
        );

        ConsumerRecord<String, String> succeededRecord = records.stream()
                .filter(r -> r.topic().equals(SagaTopics.PAYMENT_SUCCEEDED) && successBookingId.toString().equals(r.key()))
                .findFirst()
                .orElseThrow();
        PaymentSucceededEvent succeededPayload = objectMapper.readValue(succeededRecord.value(), PaymentSucceededEvent.class);
        assertThat(succeededPayload.paymentId()).isEqualTo(successResp.getBody().paymentId());
        assertThat(succeededPayload.bookingId()).isEqualTo(successBookingId);
        assertThat(succeededPayload.userId()).isEqualTo(10L);
        assertThat(succeededPayload.amount()).isEqualByComparingTo("150000.00");

        ConsumerRecord<String, String> failedRecord = records.stream()
                .filter(r -> r.topic().equals(SagaTopics.PAYMENT_FAILED) && failedBookingId.toString().equals(r.key()))
                .findFirst()
                .orElseThrow();
        PaymentFailedEvent failedPayload = objectMapper.readValue(failedRecord.value(), PaymentFailedEvent.class);
        assertThat(failedPayload.paymentId()).isEqualTo(failedResp.getBody().paymentId());
        assertThat(failedPayload.bookingId()).isEqualTo(failedBookingId);
        assertThat(failedPayload.userId()).isEqualTo(11L);
        assertThat(failedPayload.failureReason()).isEqualTo("CARD_DECLINED");
    }

    private ResponseEntity<PaymentResponse> postPayment(String userId, String idempotencyKey, CreatePaymentRequest body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-User-Id", userId);
        headers.set("Idempotency-Key", idempotencyKey);
        return restTemplate.postForEntity("/api/v1/payments", new HttpEntity<>(body, headers), PaymentResponse.class);
    }

    private List<ConsumerRecord<String, String>> consumeRecords(List<String> topics, int minExpected) {
        Properties props = new Properties();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "test-payment-relay-" + UUID.randomUUID());
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());

        List<ConsumerRecord<String, String>> collected = new ArrayList<>();
        try (Consumer<String, String> consumer = new KafkaConsumer<>(props)) {
            consumer.subscribe(topics);
            long deadline = System.currentTimeMillis() + 10_000L;
            while (collected.size() < minExpected && System.currentTimeMillis() < deadline) {
                ConsumerRecords<String, String> polled = consumer.poll(Duration.ofMillis(250));
                polled.forEach(collected::add);
            }
        }
        return collected;
    }
}
