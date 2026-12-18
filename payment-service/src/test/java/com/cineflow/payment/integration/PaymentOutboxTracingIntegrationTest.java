package com.cineflow.payment.integration;

import com.cineflow.common.event.SagaTopics;
import com.cineflow.payment.dto.CreatePaymentRequest;
import com.cineflow.payment.dto.MockPaymentOutcome;
import com.cineflow.payment.dto.PaymentResponse;
import com.cineflow.payment.entity.OutboxEvent;
import com.cineflow.payment.entity.OutboxStatus;
import com.cineflow.payment.messaging.PaymentOutboxRelayService;
import com.cineflow.payment.repository.OutboxEventRepository;
import com.cineflow.payment.repository.PaymentRepository;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.TestPropertySource;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@AutoConfigureObservability
@TestPropertySource(properties = "management.zipkin.tracing.export.enabled=false")
class PaymentOutboxTracingIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private PaymentOutboxRelayService paymentOutboxRelayService;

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
    void shouldPersistTraceparentInOutboxAndPropagateSameTraceIdToKafka() {
        String incomingTraceId = "4bf92f3577b34da6a3ce929d0e0e4736";
        String incomingTraceparent = "00-" + incomingTraceId + "-00f067aa0ba902b7-01";
        UUID bookingId = UUID.randomUUID();

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-User-Id", "42");
        headers.set("Idempotency-Key", "trace-payment-" + UUID.randomUUID());
        headers.set("traceparent", incomingTraceparent);

        CreatePaymentRequest body = new CreatePaymentRequest(
                bookingId,
                new BigDecimal("120000.00"),
                MockPaymentOutcome.SUCCESS,
                null
        );

        ResponseEntity<PaymentResponse> response = restTemplate.postForEntity(
                "/api/v1/payments",
                new HttpEntity<>(body, headers),
                PaymentResponse.class
        );
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);

        List<OutboxEvent> savedEvents = outboxEventRepository.findAll();
        assertThat(savedEvents).hasSize(1);
        OutboxEvent outboxEvent = savedEvents.get(0);
        assertThat(outboxEvent.getTraceparent())
                .isNotNull()
                .startsWith("00-" + incomingTraceId + "-");

        int published = paymentOutboxRelayService.relayPendingEvents();
        assertThat(published).isEqualTo(1);

        ConsumerRecord<String, String> record = consumeRecordForKey(SagaTopics.PAYMENT_SUCCEEDED, bookingId.toString());
        Header traceparentHeader = record.headers().lastHeader("traceparent");
        assertThat(traceparentHeader).isNotNull();
        String kafkaTraceparent = new String(traceparentHeader.value(), StandardCharsets.UTF_8);
        assertThat(kafkaTraceparent).startsWith("00-" + incomingTraceId + "-");
    }

    @Test
    void shouldRelayOutboxEventNormallyWhenTraceparentIsNull() {
        UUID bookingId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();

        OutboxEvent nullTraceEvent = OutboxEvent.builder()
                .id(eventId)
                .aggregateType("PAYMENT")
                .aggregateId(UUID.randomUUID().toString())
                .eventType("PAYMENT_FAILED")
                .payload("{\"eventId\":\"" + eventId + "\",\"bookingId\":\"" + bookingId + "\"}")
                .status(OutboxStatus.NEW)
                .traceparent(null)
                .createdAt(Instant.now())
                .build();
        outboxEventRepository.save(nullTraceEvent);

        int published = paymentOutboxRelayService.relayPendingEvents();
        assertThat(published).isEqualTo(1);

        OutboxEvent relayed = outboxEventRepository.findById(eventId).orElseThrow();
        assertThat(relayed.getStatus()).isEqualTo(OutboxStatus.SENT);

        ConsumerRecord<String, String> record = consumeRecordForKey(SagaTopics.PAYMENT_FAILED, bookingId.toString());
        assertThat(record.key()).isEqualTo(bookingId.toString());
    }

    private ConsumerRecord<String, String> consumeRecordForKey(String topic, String expectedKey) {
        Properties props = new Properties();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "test-payment-trace-" + UUID.randomUUID());
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());

        try (Consumer<String, String> consumer = new KafkaConsumer<>(props)) {
            consumer.subscribe(List.of(topic));
            long deadline = System.currentTimeMillis() + 10_000L;
            while (System.currentTimeMillis() < deadline) {
                ConsumerRecords<String, String> polled = consumer.poll(Duration.ofMillis(250));
                for (ConsumerRecord<String, String> record : polled) {
                    if (expectedKey.equals(record.key())) {
                        return record;
                    }
                }
            }
        }
        throw new AssertionError("Did not receive Kafka record on topic " + topic + " with key " + expectedKey);
    }
}
