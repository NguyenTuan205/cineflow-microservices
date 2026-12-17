package com.cineflow.notification.integration;

import com.cineflow.common.event.BookingCancelledEvent;
import com.cineflow.common.event.BookingConfirmedEvent;
import com.cineflow.common.event.NonRetryableEventException;
import com.cineflow.common.event.PaymentRefundedEvent;
import com.cineflow.common.event.SagaTopics;
import com.cineflow.notification.dto.NotificationType;
import com.cineflow.notification.service.InMemoryNotificationStore;
import com.cineflow.notification.service.NotificationService;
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
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.testcontainers.kafka.KafkaContainer;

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

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@TestPropertySource(properties = {
        "notification.kafka.retry.max-retries=3",
        "notification.kafka.retry.initial-interval=50ms",
        "notification.kafka.retry.multiplier=2.0",
        "notification.kafka.retry.max-interval=200ms"
})
class NotificationKafkaDltIntegrationTest {

    private static final String GROUP_ID = "notification-service";

    @ServiceConnection
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka-native:3.8.0");

    static {
        KAFKA.start();
    }

    @Autowired
    private KafkaTemplate<String, String> kafkaTemplate;

    @Autowired
    private InMemoryNotificationStore notificationStore;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoSpyBean
    private NotificationService notificationService;

    @BeforeEach
    void resetState() {
        Mockito.reset(notificationService);
        notificationStore.clear();
    }

    @Test
    void shouldRecoverFromTransientFailureOnRetryWithoutPublishingToDlt() throws Exception {
        UUID bookingId = UUID.randomUUID();
        BookingConfirmedEvent event = new BookingConfirmedEvent(
                UUID.randomUUID(),
                bookingId,
                50L,
                101L,
                List.of(1L),
                List.of("A1"),
                new BigDecimal("95000.00"),
                Instant.now()
        );

        AtomicInteger attempts = new AtomicInteger(0);
        doAnswer(invocation -> {
            if (attempts.incrementAndGet() <= 2) {
                throw new RuntimeException("Transient notification glitch");
            }
            return invocation.callRealMethod();
        }).when(notificationService).handleBookingConfirmed(any(BookingConfirmedEvent.class));

        send(SagaTopics.BOOKING_CONFIRMED, bookingId.toString(), objectMapper.writeValueAsString(event));

        awaitUntil(() -> attempts.get() == 3 && !notificationStore.find(bookingId, null).isEmpty(), 10_000L);
        assertThat(attempts.get()).isEqualTo(3);
        assertThat(notificationStore.find(bookingId, null))
                .singleElement()
                .satisfies(record -> assertThat(record.type()).isEqualTo(NotificationType.TICKET_ISSUED));

        String dltTopic = SagaTopics.dltTopic(SagaTopics.BOOKING_CONFIRMED, GROUP_ID);
        assertThat(pollForKey(dltTopic, bookingId.toString(), 1_000L)).isNull();
    }

    @Test
    void shouldRouteExhaustedRetriesToPerServiceDltWithDiagnosticHeaders() throws Exception {
        UUID bookingId = UUID.randomUUID();
        BookingCancelledEvent event = new BookingCancelledEvent(
                UUID.randomUUID(),
                bookingId,
                50L,
                102L,
                List.of(2L),
                "USER_CANCELLED",
                Instant.now()
        );
        String payload = objectMapper.writeValueAsString(event);

        doThrow(new RuntimeException("Persistent notification delivery outage"))
                .when(notificationService)
                .handleBookingCancelled(any(BookingCancelledEvent.class));

        send(SagaTopics.BOOKING_CANCELLED, bookingId.toString(), payload);

        String dltTopic = SagaTopics.dltTopic(SagaTopics.BOOKING_CANCELLED, GROUP_ID);
        ConsumerRecord<String, String> dltRecord = pollForKey(dltTopic, bookingId.toString(), 10_000L);

        assertThat(dltRecord).isNotNull();
        assertThat(dltRecord.value()).isEqualTo(payload);
        assertThat(headerAsString(dltRecord, KafkaHeaders.DLT_ORIGINAL_TOPIC)).isEqualTo(SagaTopics.BOOKING_CANCELLED);
        assertThat(dltRecord.headers().lastHeader(KafkaHeaders.DLT_ORIGINAL_PARTITION)).isNotNull();
        assertThat(dltRecord.headers().lastHeader(KafkaHeaders.DLT_ORIGINAL_OFFSET)).isNotNull();
        assertThat(headerAsString(dltRecord, KafkaHeaders.DLT_ORIGINAL_CONSUMER_GROUP)).isEqualTo(GROUP_ID);
        assertThat(headerAsString(dltRecord, KafkaHeaders.DLT_EXCEPTION_MESSAGE)).contains("Persistent notification delivery outage");
        assertThat(headerAsString(dltRecord, KafkaHeaders.DLT_EXCEPTION_FQCN)).isNotBlank();
        assertThat(headerAsString(dltRecord, KafkaHeaders.DLT_EXCEPTION_STACKTRACE)).isNotBlank();

        verify(notificationService, times(4)).handleBookingCancelled(any(BookingCancelledEvent.class));
    }

    @Test
    void shouldRouteMalformedAndIncompletePoisonPillsStraightToDltWithoutRetries() throws Exception {
        String malformedKey = "malformed-" + UUID.randomUUID();
        String incompleteConfirmedKey = "incomplete-confirmed-" + UUID.randomUUID();
        String incompleteCancelledKey = "incomplete-cancelled-" + UUID.randomUUID();
        String incompleteRefundedKey = "incomplete-refunded-" + UUID.randomUUID();

        send(SagaTopics.BOOKING_CONFIRMED, malformedKey, "{not-valid-json");
        send(SagaTopics.BOOKING_CONFIRMED, incompleteConfirmedKey, "{}");
        send(SagaTopics.BOOKING_CANCELLED, incompleteCancelledKey, "{}");
        send(SagaTopics.PAYMENT_REFUNDED, incompleteRefundedKey, "{}");

        // Sentinel valid event must still be recorded after poison pills
        UUID sentinelBookingId = UUID.randomUUID();
        BookingConfirmedEvent sentinel = new BookingConfirmedEvent(
                UUID.randomUUID(),
                sentinelBookingId,
                51L,
                103L,
                List.of(4L),
                List.of("B1"),
                new BigDecimal("95000.00"),
                Instant.now()
        );
        send(SagaTopics.BOOKING_CONFIRMED, sentinelBookingId.toString(), objectMapper.writeValueAsString(sentinel));

        awaitUntil(() -> !notificationStore.find(sentinelBookingId, null).isEmpty(), 10_000L);

        assertPoisonPillDltRecord(
                pollForKey(SagaTopics.dltTopic(SagaTopics.BOOKING_CONFIRMED, GROUP_ID), malformedKey, 10_000L),
                "{not-valid-json",
                SagaTopics.BOOKING_CONFIRMED
        );
        assertPoisonPillDltRecord(
                pollForKey(SagaTopics.dltTopic(SagaTopics.BOOKING_CONFIRMED, GROUP_ID), incompleteConfirmedKey, 10_000L),
                "{}",
                SagaTopics.BOOKING_CONFIRMED
        );
        assertPoisonPillDltRecord(
                pollForKey(SagaTopics.dltTopic(SagaTopics.BOOKING_CANCELLED, GROUP_ID), incompleteCancelledKey, 10_000L),
                "{}",
                SagaTopics.BOOKING_CANCELLED
        );
        assertPoisonPillDltRecord(
                pollForKey(SagaTopics.dltTopic(SagaTopics.PAYMENT_REFUNDED, GROUP_ID), incompleteRefundedKey, 10_000L),
                "{}",
                SagaTopics.PAYMENT_REFUNDED
        );

        // handleBookingConfirmed invoked once for "{}" (0 retries) and once for sentinel (never for malformed JSON)
        verify(notificationService, timeout(10_000).times(2)).handleBookingConfirmed(any(BookingConfirmedEvent.class));
        verify(notificationService, timeout(10_000).times(1)).handleBookingCancelled(any(BookingCancelledEvent.class));
        verify(notificationService, timeout(10_000).times(1)).handlePaymentRefunded(any(PaymentRefundedEvent.class));
    }

    private void assertPoisonPillDltRecord(ConsumerRecord<String, String> dltRecord, String expectedPayload, String originalTopic) {
        assertThat(dltRecord).isNotNull();
        assertThat(dltRecord.value()).isEqualTo(expectedPayload);
        assertThat(headerAsString(dltRecord, KafkaHeaders.DLT_ORIGINAL_TOPIC)).isEqualTo(originalTopic);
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
