package com.cineflow.booking.integration;

import com.cineflow.booking.entity.Booking;
import com.cineflow.booking.entity.BookingItem;
import com.cineflow.booking.entity.BookingStatus;
import com.cineflow.booking.entity.OutboxEvent;
import com.cineflow.booking.entity.OutboxStatus;
import com.cineflow.booking.messaging.BookingOutboxRelayService;
import com.cineflow.booking.repository.BookingRepository;
import com.cineflow.booking.repository.OutboxEventRepository;
import com.cineflow.booking.service.BookingExpiryService;
import com.cineflow.common.event.PaymentSucceededEvent;
import com.cineflow.common.event.SagaTopics;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.header.internals.RecordHeader;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Properties;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class BookingOutboxTracingIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private BookingRepository bookingRepository;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private BookingOutboxRelayService bookingOutboxRelayService;

    @Autowired
    private BookingExpiryService bookingExpiryService;

    @Autowired
    private ObjectMapper objectMapper;

    @BeforeEach
    void resetState() {
        outboxEventRepository.deleteAll();
        bookingRepository.deleteAll();
    }

    @Test
    void shouldPreserveTraceIdFromPaymentSucceededKafkaEventThroughBookingOutboxToBookingConfirmed() throws Exception {
        String incomingTraceId = "5af92f3577b34da6a3ce929d0e0e4736";
        String incomingTraceparent = "00-" + incomingTraceId + "-00f067aa0ba902b7-01";

        Booking booking = savePendingBooking(Instant.now().plusSeconds(600));
        PaymentSucceededEvent paymentEvent = new PaymentSucceededEvent(
                UUID.randomUUID(),
                UUID.randomUUID(),
                booking.getId(),
                booking.getUserId(),
                booking.getTotalAmount(),
                Instant.now()
        );
        String payload = objectMapper.writeValueAsString(paymentEvent);

        ProducerRecord<String, String> producerRecord = new ProducerRecord<>(
                SagaTopics.PAYMENT_SUCCEEDED,
                null,
                booking.getId().toString(),
                payload,
                List.of(new RecordHeader("traceparent", incomingTraceparent.getBytes(StandardCharsets.UTF_8)))
        );
        sendRawRecord(producerRecord);

        OutboxEvent confirmedOutbox = awaitOutboxEvent(booking.getId().toString(), "BOOKING_CONFIRMED");
        assertThat(confirmedOutbox.getTraceparent())
                .isNotNull()
                .startsWith("00-" + incomingTraceId + "-");

        int published = bookingOutboxRelayService.relayPendingEvents();
        assertThat(published).isEqualTo(1);

        ConsumerRecord<String, String> confirmedRecord = consumeRecordForKey(
                SagaTopics.BOOKING_CONFIRMED,
                booking.getId().toString()
        );
        Header traceparentHeader = confirmedRecord.headers().lastHeader("traceparent");
        assertThat(traceparentHeader).isNotNull();
        String kafkaTraceparent = new String(traceparentHeader.value(), StandardCharsets.UTF_8);
        assertThat(kafkaTraceparent).startsWith("00-" + incomingTraceId + "-");
    }

    @Test
    void shouldStartObservationSpanForBookingExpiryAndPropagateTraceparentToBookingExpiredKafkaEvent() {
        Booking overdueBooking = savePendingBooking(Instant.now().minusSeconds(60));

        int expiredCount = bookingExpiryService.expireOverdueBookings();
        assertThat(expiredCount).isEqualTo(1);

        List<OutboxEvent> outboxEvents = outboxEventRepository.findAll();
        assertThat(outboxEvents).hasSize(1);
        OutboxEvent expiredOutbox = outboxEvents.get(0);
        assertThat(expiredOutbox.getEventType()).isEqualTo("BOOKING_EXPIRED");
        assertThat(expiredOutbox.getStatus()).isEqualTo(OutboxStatus.NEW);
        assertThat(expiredOutbox.getTraceparent())
                .isNotNull()
                .matches("^00-[0-9a-f]{32}-[0-9a-f]{16}-0[01]$");

        String expiryTraceId = expiredOutbox.getTraceparent().split("-")[1];

        int published = bookingOutboxRelayService.relayPendingEvents();
        assertThat(published).isEqualTo(1);

        ConsumerRecord<String, String> expiredRecord = consumeRecordForKey(
                SagaTopics.BOOKING_EXPIRED,
                overdueBooking.getId().toString()
        );
        Header traceparentHeader = expiredRecord.headers().lastHeader("traceparent");
        assertThat(traceparentHeader).isNotNull();
        String kafkaTraceparent = new String(traceparentHeader.value(), StandardCharsets.UTF_8);
        assertThat(kafkaTraceparent).startsWith("00-" + expiryTraceId + "-");
    }

    private Booking savePendingBooking(Instant expiresAt) {
        Booking booking = Booking.builder()
                .id(UUID.randomUUID())
                .userId(42L)
                .showtimeId(100L)
                .totalAmount(new BigDecimal("120000.00"))
                .status(BookingStatus.PENDING)
                .expiresAt(expiresAt)
                .createdAt(Instant.now())
                .build();
        booking.addItem(BookingItem.builder()
                .showtimeSeatId(1001L)
                .seatCode("A1")
                .price(new BigDecimal("120000.00"))
                .build());
        return bookingRepository.save(booking);
    }

    private OutboxEvent awaitOutboxEvent(String aggregateId, String eventType) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 10_000L;
        while (System.currentTimeMillis() < deadline) {
            List<OutboxEvent> events = outboxEventRepository.findAll();
            for (OutboxEvent event : events) {
                if (aggregateId.equals(event.getAggregateId()) && eventType.equals(event.getEventType())) {
                    return event;
                }
            }
            Thread.sleep(100);
        }
        throw new AssertionError("Timed out waiting for outbox event " + eventType + " for aggregate " + aggregateId);
    }

    private void sendRawRecord(ProducerRecord<String, String> record) throws Exception {
        Properties props = new Properties();
        props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        try (Producer<String, String> producer = new KafkaProducer<>(props)) {
            producer.send(record).get();
        }
    }

    private ConsumerRecord<String, String> consumeRecordForKey(String topic, String expectedKey) {
        Properties props = new Properties();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "test-booking-trace-" + UUID.randomUUID());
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
