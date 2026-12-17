package com.cineflow.booking.integration;

import com.cineflow.booking.entity.Booking;
import com.cineflow.booking.entity.BookingItem;
import com.cineflow.booking.entity.BookingStatus;
import com.cineflow.booking.repository.BookingRepository;
import com.cineflow.booking.repository.OutboxEventRepository;
import com.cineflow.booking.service.BookingPaymentSagaService;
import com.cineflow.common.event.NonRetryableEventException;
import com.cineflow.common.event.PaymentFailedEvent;
import com.cineflow.common.event.PaymentSucceededEvent;
import com.cineflow.common.event.SagaTopics;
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
        "spring.kafka.consumer.group-id=booking-service-dlt-test",
        "booking.kafka.retry.max-retries=3",
        "booking.kafka.retry.initial-interval=50ms",
        "booking.kafka.retry.multiplier=2.0",
        "booking.kafka.retry.max-interval=200ms"
})
class BookingKafkaDltIntegrationTest extends AbstractIntegrationTest {

    private static final String GROUP_ID = "booking-service-dlt-test";

    @Autowired
    private KafkaTemplate<String, String> kafkaTemplate;

    @Autowired
    private BookingRepository bookingRepository;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoSpyBean
    private BookingPaymentSagaService bookingPaymentSagaService;

    @BeforeEach
    void resetState() {
        Mockito.reset(bookingPaymentSagaService);
        outboxEventRepository.deleteAll();
        bookingRepository.deleteAll();
    }

    @Test
    void shouldRecoverFromTransientFailureOnRetryWithoutPublishingToDlt() throws Exception {
        Instant now = Instant.now();
        Booking booking = savePendingBooking(10L, 100L, now.plusSeconds(300), 1001L);

        PaymentSucceededEvent event = new PaymentSucceededEvent(
                UUID.randomUUID(),
                UUID.randomUUID(),
                booking.getId(),
                10L,
                new BigDecimal("90000.00"),
                now
        );

        AtomicInteger attempts = new AtomicInteger(0);
        doAnswer(invocation -> {
            if (attempts.incrementAndGet() <= 2) {
                throw new RuntimeException("Transient booking DB hiccup");
            }
            return invocation.callRealMethod();
        }).when(bookingPaymentSagaService).handlePaymentSucceeded(any(PaymentSucceededEvent.class));

        send(SagaTopics.PAYMENT_SUCCEEDED, booking.getId().toString(), objectMapper.writeValueAsString(event));

        awaitUntil(() -> attempts.get() == 3 && isBookingStatus(booking.getId(), BookingStatus.CONFIRMED), 10_000L);
        assertThat(attempts.get()).isEqualTo(3);

        String dltTopic = SagaTopics.dltTopic(SagaTopics.PAYMENT_SUCCEEDED, GROUP_ID);
        assertThat(pollForKey(dltTopic, booking.getId().toString(), 1_000L)).isNull();
    }

    @Test
    void shouldRouteExhaustedRetriesToPerServiceDltWithDiagnosticHeaders() throws Exception {
        UUID bookingId = UUID.randomUUID();
        PaymentSucceededEvent event = new PaymentSucceededEvent(
                UUID.randomUUID(),
                UUID.randomUUID(),
                bookingId,
                20L,
                new BigDecimal("90000.00"),
                Instant.now()
        );
        String payload = objectMapper.writeValueAsString(event);

        doThrow(new RuntimeException("Persistent booking DB outage"))
                .when(bookingPaymentSagaService)
                .handlePaymentSucceeded(any(PaymentSucceededEvent.class));

        send(SagaTopics.PAYMENT_SUCCEEDED, bookingId.toString(), payload);

        String dltTopic = SagaTopics.dltTopic(SagaTopics.PAYMENT_SUCCEEDED, GROUP_ID);
        ConsumerRecord<String, String> dltRecord = pollForKey(dltTopic, bookingId.toString(), 10_000L);

        assertThat(dltRecord).isNotNull();
        assertThat(dltRecord.value()).isEqualTo(payload);
        assertThat(headerAsString(dltRecord, KafkaHeaders.DLT_ORIGINAL_TOPIC)).isEqualTo(SagaTopics.PAYMENT_SUCCEEDED);
        assertThat(dltRecord.headers().lastHeader(KafkaHeaders.DLT_ORIGINAL_PARTITION)).isNotNull();
        assertThat(dltRecord.headers().lastHeader(KafkaHeaders.DLT_ORIGINAL_OFFSET)).isNotNull();
        assertThat(headerAsString(dltRecord, KafkaHeaders.DLT_ORIGINAL_CONSUMER_GROUP)).isEqualTo(GROUP_ID);
        assertThat(headerAsString(dltRecord, KafkaHeaders.DLT_EXCEPTION_MESSAGE)).contains("Persistent booking DB outage");
        assertThat(headerAsString(dltRecord, KafkaHeaders.DLT_EXCEPTION_FQCN)).isNotBlank();
        assertThat(headerAsString(dltRecord, KafkaHeaders.DLT_EXCEPTION_STACKTRACE)).isNotBlank();

        verify(bookingPaymentSagaService, times(4)).handlePaymentSucceeded(any(PaymentSucceededEvent.class));
    }

    @Test
    void shouldRouteMalformedAndIncompletePoisonPillsStraightToDltWithoutRetries() throws Exception {
        Instant now = Instant.now();
        String malformedKey = "malformed-" + UUID.randomUUID();
        String incompleteSucceededKey = "incomplete-succeeded-" + UUID.randomUUID();
        String incompleteFailedKey = "incomplete-failed-" + UUID.randomUUID();

        send(SagaTopics.PAYMENT_SUCCEEDED, malformedKey, "{not-valid-json");
        send(SagaTopics.PAYMENT_SUCCEEDED, incompleteSucceededKey, "{}");
        send(SagaTopics.PAYMENT_FAILED, incompleteFailedKey, "{}");

        // Sentinel valid event must still confirm after poison pills
        Booking sentinel = savePendingBooking(30L, 300L, now.plusSeconds(300), 3001L);
        PaymentSucceededEvent sentinelEvent = new PaymentSucceededEvent(
                UUID.randomUUID(),
                UUID.randomUUID(),
                sentinel.getId(),
                30L,
                new BigDecimal("90000.00"),
                now
        );
        send(SagaTopics.PAYMENT_SUCCEEDED, sentinel.getId().toString(), objectMapper.writeValueAsString(sentinelEvent));

        awaitUntil(() -> isBookingStatus(sentinel.getId(), BookingStatus.CONFIRMED), 10_000L);

        String succeededDltTopic = SagaTopics.dltTopic(SagaTopics.PAYMENT_SUCCEEDED, GROUP_ID);
        String failedDltTopic = SagaTopics.dltTopic(SagaTopics.PAYMENT_FAILED, GROUP_ID);

        assertPoisonPillDltRecord(pollForKey(succeededDltTopic, malformedKey, 10_000L), "{not-valid-json", SagaTopics.PAYMENT_SUCCEEDED);
        assertPoisonPillDltRecord(pollForKey(succeededDltTopic, incompleteSucceededKey, 10_000L), "{}", SagaTopics.PAYMENT_SUCCEEDED);
        assertPoisonPillDltRecord(pollForKey(failedDltTopic, incompleteFailedKey, 10_000L), "{}", SagaTopics.PAYMENT_FAILED);

        // handlePaymentSucceeded invoked once for "{}" (0 retries) and once for sentinel (never for malformed JSON)
        verify(bookingPaymentSagaService, timeout(10_000).times(2)).handlePaymentSucceeded(any(PaymentSucceededEvent.class));
        // handlePaymentFailed invoked once for "{}" (0 retries)
        verify(bookingPaymentSagaService, timeout(10_000).times(1)).handlePaymentFailed(any(PaymentFailedEvent.class));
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

    private Booking savePendingBooking(Long userId, Long showtimeId, Instant expiresAt, Long showtimeSeatId) {
        Booking booking = Booking.builder()
                .id(UUID.randomUUID())
                .userId(userId)
                .showtimeId(showtimeId)
                .totalAmount(new BigDecimal("90000.00"))
                .status(BookingStatus.PENDING)
                .expiresAt(expiresAt)
                .build();
        booking.addItem(BookingItem.builder()
                .showtimeSeatId(showtimeSeatId)
                .seatCode("A1")
                .price(new BigDecimal("90000.00"))
                .build());
        return bookingRepository.saveAndFlush(booking);
    }

    private boolean isBookingStatus(UUID bookingId, BookingStatus expected) {
        return bookingRepository.findById(bookingId)
                .map(b -> b.getStatus() == expected)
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
