package com.cineflow.payment.integration;

import com.cineflow.common.event.NonRetryableEventException;
import com.cineflow.common.event.PaymentRefundRequestedEvent;
import com.cineflow.common.event.SagaTopics;
import com.cineflow.payment.entity.Payment;
import com.cineflow.payment.entity.PaymentStatus;
import com.cineflow.payment.repository.OutboxEventRepository;
import com.cineflow.payment.repository.PaymentRepository;
import com.cineflow.payment.service.PaymentRefundService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@TestPropertySource(properties = {
        "spring.kafka.consumer.group-id=payment-service-dlt-test",
        "payment.kafka.retry.max-retries=3",
        "payment.kafka.retry.initial-interval=50ms",
        "payment.kafka.retry.multiplier=2.0",
        "payment.kafka.retry.max-interval=200ms"
})
class PaymentKafkaDltIntegrationTest extends AbstractIntegrationTest {

    private static final String GROUP_ID = "payment-service-dlt-test";

    @Autowired
    private KafkaTemplate<String, String> kafkaTemplate;

    @Autowired
    private PaymentRepository paymentRepository;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoSpyBean
    private PaymentRefundService paymentRefundService;

    @BeforeEach
    void resetState() {
        Mockito.reset(paymentRefundService);
        outboxEventRepository.deleteAll();
        paymentRepository.deleteAll();
    }

    @Test
    void shouldRecoverFromTransientFailureOnRetryWithoutPublishingToDlt() throws Exception {
        UUID bookingId = UUID.randomUUID();
        Payment payment = saveSuccessPayment(bookingId, 10L);

        PaymentRefundRequestedEvent event = new PaymentRefundRequestedEvent(
                UUID.randomUUID(),
                payment.getId(),
                bookingId,
                10L,
                payment.getAmount(),
                "LATE_PAYMENT",
                Instant.now()
        );

        AtomicInteger attempts = new AtomicInteger(0);
        doAnswer(invocation -> {
            if (attempts.incrementAndGet() <= 2) {
                throw new RuntimeException("Transient payment DB hiccup");
            }
            return invocation.callRealMethod();
        }).when(paymentRefundService).processRefund(any(PaymentRefundRequestedEvent.class));

        send(SagaTopics.PAYMENT_REFUND_REQUESTED, bookingId.toString(), objectMapper.writeValueAsString(event));

        awaitUntil(() -> attempts.get() == 3 && isPaymentStatus(payment.getId(), PaymentStatus.REFUNDED), 10_000L);
        assertThat(attempts.get()).isEqualTo(3);

        String dltTopic = SagaTopics.dltTopic(SagaTopics.PAYMENT_REFUND_REQUESTED, GROUP_ID);
        assertThat(pollForKey(dltTopic, bookingId.toString(), 1_000L)).isNull();
    }

    @Test
    void shouldRouteExhaustedRetriesToPerServiceDltWithDiagnosticHeaders() throws Exception {
        UUID bookingId = UUID.randomUUID();
        PaymentRefundRequestedEvent event = new PaymentRefundRequestedEvent(
                UUID.randomUUID(),
                UUID.randomUUID(),
                bookingId,
                20L,
                new BigDecimal("150000.00"),
                "LATE_PAYMENT",
                Instant.now()
        );
        String payload = objectMapper.writeValueAsString(event);

        doThrow(new RuntimeException("Persistent payment DB outage"))
                .when(paymentRefundService)
                .processRefund(any(PaymentRefundRequestedEvent.class));

        send(SagaTopics.PAYMENT_REFUND_REQUESTED, bookingId.toString(), payload);

        String dltTopic = SagaTopics.dltTopic(SagaTopics.PAYMENT_REFUND_REQUESTED, GROUP_ID);
        ConsumerRecord<String, String> dltRecord = pollForKey(dltTopic, bookingId.toString(), 10_000L);

        assertThat(dltRecord).isNotNull();
        assertThat(dltRecord.value()).isEqualTo(payload);
        assertThat(headerAsString(dltRecord, KafkaHeaders.DLT_ORIGINAL_TOPIC)).isEqualTo(SagaTopics.PAYMENT_REFUND_REQUESTED);
        assertThat(dltRecord.headers().lastHeader(KafkaHeaders.DLT_ORIGINAL_PARTITION)).isNotNull();
        assertThat(dltRecord.headers().lastHeader(KafkaHeaders.DLT_ORIGINAL_OFFSET)).isNotNull();
        assertThat(headerAsString(dltRecord, KafkaHeaders.DLT_ORIGINAL_CONSUMER_GROUP)).isEqualTo(GROUP_ID);
        assertThat(headerAsString(dltRecord, KafkaHeaders.DLT_EXCEPTION_MESSAGE)).contains("Persistent payment DB outage");
        assertThat(headerAsString(dltRecord, KafkaHeaders.DLT_EXCEPTION_FQCN)).isNotBlank();
        assertThat(headerAsString(dltRecord, KafkaHeaders.DLT_EXCEPTION_STACKTRACE)).isNotBlank();

        verify(paymentRefundService, times(4)).processRefund(any(PaymentRefundRequestedEvent.class));
    }

    @Test
    void shouldRouteMalformedAndIncompletePoisonPillsStraightToDltWithoutRetries() throws Exception {
        String malformedKey = "malformed-" + UUID.randomUUID();
        String incompleteKey = "incomplete-" + UUID.randomUUID();

        send(SagaTopics.PAYMENT_REFUND_REQUESTED, malformedKey, "{not-valid-json");
        send(SagaTopics.PAYMENT_REFUND_REQUESTED, incompleteKey, "{}");

        // Sentinel valid refund request must still succeed after poison pills
        UUID sentinelBookingId = UUID.randomUUID();
        Payment sentinelPayment = saveSuccessPayment(sentinelBookingId, 30L);
        PaymentRefundRequestedEvent sentinelEvent = new PaymentRefundRequestedEvent(
                UUID.randomUUID(),
                sentinelPayment.getId(),
                sentinelBookingId,
                30L,
                sentinelPayment.getAmount(),
                "LATE_PAYMENT",
                Instant.now()
        );
        send(SagaTopics.PAYMENT_REFUND_REQUESTED, sentinelBookingId.toString(), objectMapper.writeValueAsString(sentinelEvent));

        awaitUntil(() -> isPaymentStatus(sentinelPayment.getId(), PaymentStatus.REFUNDED), 10_000L);

        String dltTopic = SagaTopics.dltTopic(SagaTopics.PAYMENT_REFUND_REQUESTED, GROUP_ID);
        assertPoisonPillDltRecord(pollForKey(dltTopic, malformedKey, 10_000L), "{not-valid-json");
        assertPoisonPillDltRecord(pollForKey(dltTopic, incompleteKey, 10_000L), "{}");

        // processRefund invoked once for "{}" (0 retries) and once for sentinel (never for malformed JSON)
        verify(paymentRefundService, timeout(10_000).times(2)).processRefund(any(PaymentRefundRequestedEvent.class));
    }

    private void assertPoisonPillDltRecord(ConsumerRecord<String, String> dltRecord, String expectedPayload) {
        assertThat(dltRecord).isNotNull();
        assertThat(dltRecord.value()).isEqualTo(expectedPayload);
        assertThat(headerAsString(dltRecord, KafkaHeaders.DLT_ORIGINAL_TOPIC)).isEqualTo(SagaTopics.PAYMENT_REFUND_REQUESTED);
        assertThat(headerAsString(dltRecord, KafkaHeaders.DLT_ORIGINAL_CONSUMER_GROUP)).isEqualTo(GROUP_ID);
        assertThat(headerAsString(dltRecord, KafkaHeaders.DLT_EXCEPTION_CAUSE_FQCN))
                .isEqualTo(NonRetryableEventException.class.getName());
        assertThat(headerAsString(dltRecord, KafkaHeaders.DLT_EXCEPTION_STACKTRACE)).isNotBlank();
    }

    private ConsumerRecord<String, String> pollForKey(String topic, String expectedKey, long timeoutMs) {
        Properties props = new Properties();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "dlt-verifier-" + UUID.randomUUID());
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());

        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(props)) {
            consumer.subscribe(List.of(topic));
            long deadline = System.currentTimeMillis() + timeoutMs;
            while (System.currentTimeMillis() < deadline) {
                ConsumerRecords<String, String> records = consumer.poll(Duration.ofMillis(200));
                for (ConsumerRecord<String, String> record : records) {
                    if (expectedKey.equals(record.key())) {
                        return record;
                    }
                }
            }
        }
        return null;
    }

    private String headerAsString(ConsumerRecord<String, String> record, String headerName) {
        Header header = record.headers().lastHeader(headerName);
        return header != null ? new String(header.value(), StandardCharsets.UTF_8) : null;
    }

    private Payment saveSuccessPayment(UUID bookingId, Long userId) {
        Instant now = Instant.now();
        Payment payment = Payment.builder()
                .id(UUID.randomUUID())
                .bookingId(bookingId)
                .userId(userId)
                .idempotencyKey("idem-" + UUID.randomUUID())
                .requestHash("hash-" + UUID.randomUUID())
                .amount(new BigDecimal("150000.00"))
                .status(PaymentStatus.SUCCESS)
                .createdAt(now)
                .updatedAt(now)
                .build();
        return paymentRepository.saveAndFlush(payment);
    }

    private boolean isPaymentStatus(UUID paymentId, PaymentStatus expected) {
        return paymentRepository.findById(paymentId)
                .map(p -> p.getStatus() == expected)
                .orElse(false);
    }

    private void send(String topic, String key, String payload) throws Exception {
        kafkaTemplate.send(topic, key, payload).get(5, TimeUnit.SECONDS);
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
}
