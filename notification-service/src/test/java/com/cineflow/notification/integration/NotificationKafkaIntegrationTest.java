package com.cineflow.notification.integration;

import com.cineflow.common.event.BookingCancelledEvent;
import com.cineflow.common.event.BookingConfirmedEvent;
import com.cineflow.common.event.PaymentRefundedEvent;
import com.cineflow.common.event.SagaTopics;
import com.cineflow.notification.dto.NotificationRecord;
import com.cineflow.notification.dto.NotificationType;
import com.cineflow.notification.service.InMemoryNotificationStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.kafka.core.KafkaTemplate;
import org.testcontainers.kafka.KafkaContainer;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "spring.kafka.producer.key-serializer=org.apache.kafka.common.serialization.StringSerializer",
                "spring.kafka.producer.value-serializer=org.apache.kafka.common.serialization.StringSerializer"
        }
)
class NotificationKafkaIntegrationTest {

    @ServiceConnection
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka-native:3.8.0");

    static {
        KAFKA.start();
    }

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private KafkaTemplate<String, String> kafkaTemplate;

    @Autowired
    private InMemoryNotificationStore notificationStore;

    @Autowired
    private ObjectMapper objectMapper;

    @BeforeEach
    void resetStore() {
        notificationStore.clear();
    }

    @Test
    void shouldConsumeAllThreeTopicsExposeFilteredQueryApiAndDeduplicateEvents() throws Exception {
        UUID confirmedBookingId = UUID.randomUUID();
        UUID cancelledBookingId = UUID.randomUUID();
        UUID refundedBookingId = UUID.randomUUID();
        UUID sentinelBookingId = UUID.randomUUID();

        BookingConfirmedEvent confirmed = new BookingConfirmedEvent(
                UUID.randomUUID(),
                confirmedBookingId,
                50L,
                101L,
                List.of(1L, 2L),
                List.of("A1", "A2"),
                new BigDecimal("180000.00"),
                Instant.now()
        );
        BookingCancelledEvent cancelled = new BookingCancelledEvent(
                UUID.randomUUID(),
                cancelledBookingId,
                50L,
                102L,
                List.of(3L),
                "USER_CANCELLED",
                Instant.now()
        );
        PaymentRefundedEvent refunded = new PaymentRefundedEvent(
                UUID.randomUUID(),
                UUID.randomUUID(),
                refundedBookingId,
                101L,
                new BigDecimal("90000.00"),
                "LATE_PAYMENT",
                Instant.now()
        );

        send(SagaTopics.BOOKING_CONFIRMED, confirmedBookingId.toString(), objectMapper.writeValueAsString(confirmed));
        // Duplicate delivery of the exact same booking.confirmed eventId
        send(SagaTopics.BOOKING_CONFIRMED, confirmedBookingId.toString(), objectMapper.writeValueAsString(confirmed));
        // Malformed JSON and "null" on booking.confirmed followed by a sentinel event
        send(SagaTopics.BOOKING_CONFIRMED, confirmedBookingId.toString(), "{broken-json");
        send(SagaTopics.BOOKING_CONFIRMED, confirmedBookingId.toString(), "null");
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

        send(SagaTopics.BOOKING_CANCELLED, cancelledBookingId.toString(), objectMapper.writeValueAsString(cancelled));
        send(SagaTopics.PAYMENT_REFUNDED, refundedBookingId.toString(), objectMapper.writeValueAsString(refunded));

        awaitUntil(() -> fetchNotifications("/api/v1/notifications").size() == 4, 10_000L);

        List<NotificationRecord> all = fetchNotifications("/api/v1/notifications");
        assertThat(all).hasSize(4);

        // Verify booking.confirmed -> TICKET_ISSUED with deterministic mock QR code
        List<NotificationRecord> confirmedResults = fetchNotifications("/api/v1/notifications?bookingId=" + confirmedBookingId);
        assertThat(confirmedResults).hasSize(1);
        NotificationRecord ticketRecord = confirmedResults.get(0);
        assertThat(ticketRecord.type()).isEqualTo(NotificationType.TICKET_ISSUED);
        assertThat(ticketRecord.userId()).isEqualTo(101L);
        assertThat(ticketRecord.ticketCode()).isEqualTo("CINEFLOW-" + confirmedBookingId);
        assertThat(ticketRecord.message()).contains("A1, A2");

        // Verify booking.cancelled -> BOOKING_CANCELLED
        List<NotificationRecord> cancelledResults = fetchNotifications("/api/v1/notifications?bookingId=" + cancelledBookingId);
        assertThat(cancelledResults).hasSize(1);
        assertThat(cancelledResults.get(0).type()).isEqualTo(NotificationType.BOOKING_CANCELLED);
        assertThat(cancelledResults.get(0).ticketCode()).isNull();

        // Verify payment.refunded -> PAYMENT_REFUNDED
        List<NotificationRecord> refundedResults = fetchNotifications("/api/v1/notifications?bookingId=" + refundedBookingId);
        assertThat(refundedResults).hasSize(1);
        assertThat(refundedResults.get(0).type()).isEqualTo(NotificationType.PAYMENT_REFUNDED);
        assertThat(refundedResults.get(0).ticketCode()).isNull();

        // Verify userId filter (user 101 has both confirmed and refunded)
        List<NotificationRecord> user101 = fetchNotifications("/api/v1/notifications?userId=101");
        assertThat(user101).hasSize(2);
        assertThat(user101).extracting(NotificationRecord::type)
                .containsExactlyInAnyOrder(NotificationType.TICKET_ISSUED, NotificationType.PAYMENT_REFUNDED);
    }

    private List<NotificationRecord> fetchNotifications(String path) {
        ResponseEntity<List<NotificationRecord>> response = restTemplate.exchange(
                path,
                HttpMethod.GET,
                null,
                new ParameterizedTypeReference<>() {}
        );
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        return response.getBody();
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
