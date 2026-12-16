package com.cineflow.booking.integration;

import com.cineflow.booking.dto.BookingResponse;
import com.cineflow.booking.entity.Booking;
import com.cineflow.booking.entity.BookingItem;
import com.cineflow.booking.entity.BookingStatus;
import com.cineflow.booking.entity.OutboxEvent;
import com.cineflow.booking.entity.OutboxStatus;
import com.cineflow.booking.messaging.BookingOutboxRelayService;
import com.cineflow.booking.repository.BookingRepository;
import com.cineflow.booking.repository.OutboxEventRepository;
import com.cineflow.booking.service.BookingExpiryService;
import com.cineflow.common.error.ApiError;
import com.cineflow.common.event.BookingCancelledEvent;
import com.cineflow.common.event.BookingExpiredEvent;
import com.cineflow.common.event.SagaTopics;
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
import org.springframework.http.ResponseEntity;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class BookingOutboxAndCancelIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private TestRestTemplate restTemplate;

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
    void shouldCancelActivePendingBookingAndRelayCancelledAndExpiredOutboxEventsToKafka() throws Exception {
        Instant now = Instant.now();
        Booking activeBooking = saveBooking(10L, 100L, BookingStatus.PENDING, now.plusSeconds(300), 1001L, 1002L);
        Booking overdueBooking = saveBooking(11L, 100L, BookingStatus.PENDING, now.minusSeconds(60), 1003L);

        ResponseEntity<BookingResponse> cancelResponse = postCancel(activeBooking.getId(), "10", BookingResponse.class);
        assertThat(cancelResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(cancelResponse.getBody()).isNotNull();
        assertThat(cancelResponse.getBody().status()).isEqualTo(BookingStatus.CANCELLED);

        assertThat(bookingExpiryService.expireOverdueBookings()).isEqualTo(1);

        assertThat(outboxEventRepository.findAll())
                .hasSize(2)
                .allMatch(event -> event.getStatus() == OutboxStatus.NEW);

        int published = bookingOutboxRelayService.relayPendingEvents();
        assertThat(published).isEqualTo(2);
        assertThat(bookingOutboxRelayService.relayPendingEvents()).isZero();

        List<OutboxEvent> afterRelay = outboxEventRepository.findAll();
        assertThat(afterRelay)
                .hasSize(2)
                .allMatch(event -> event.getStatus() == OutboxStatus.SENT);

        List<ConsumerRecord<String, String>> records = consumeRecords(
                List.of(SagaTopics.BOOKING_CANCELLED, SagaTopics.BOOKING_EXPIRED),
                2
        );

        ConsumerRecord<String, String> cancelledRecord = records.stream()
                .filter(r -> r.topic().equals(SagaTopics.BOOKING_CANCELLED) && activeBooking.getId().toString().equals(r.key()))
                .findFirst()
                .orElseThrow();
        BookingCancelledEvent cancelledEvent = objectMapper.readValue(cancelledRecord.value(), BookingCancelledEvent.class);
        assertThat(cancelledEvent.bookingId()).isEqualTo(activeBooking.getId());
        assertThat(cancelledEvent.showtimeId()).isEqualTo(100L);
        assertThat(cancelledEvent.userId()).isEqualTo(10L);
        assertThat(cancelledEvent.showtimeSeatIds()).containsExactlyInAnyOrder(1001L, 1002L);
        assertThat(cancelledEvent.reason()).isEqualTo("USER_CANCELLED");

        ConsumerRecord<String, String> expiredRecord = records.stream()
                .filter(r -> r.topic().equals(SagaTopics.BOOKING_EXPIRED) && overdueBooking.getId().toString().equals(r.key()))
                .findFirst()
                .orElseThrow();
        BookingExpiredEvent expiredEvent = objectMapper.readValue(expiredRecord.value(), BookingExpiredEvent.class);
        assertThat(expiredEvent.bookingId()).isEqualTo(overdueBooking.getId());
        assertThat(expiredEvent.showtimeSeatIds()).containsExactly(1003L);
    }

    @Test
    void shouldRejectCancelWhenMissingForbiddenNonPendingOrAlreadyExpired() {
        Instant now = Instant.now();
        Booking activeBooking = saveBooking(20L, 200L, BookingStatus.PENDING, now.plusSeconds(300), 2001L);
        Booking confirmedBooking = saveBooking(20L, 200L, BookingStatus.CONFIRMED, now.plusSeconds(300), 2002L);
        Booking overduePending = saveBooking(20L, 200L, BookingStatus.PENDING, now.minusSeconds(10), 2003L);

        // 404 Not Found
        ResponseEntity<ApiError> notFound = postCancel(UUID.randomUUID(), "20", ApiError.class);
        assertThat(notFound.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        // 403 Forbidden (different owner)
        ResponseEntity<ApiError> forbidden = postCancel(activeBooking.getId(), "99", ApiError.class);
        assertThat(forbidden.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        // 409 Conflict (already CONFIRMED)
        ResponseEntity<ApiError> confirmedConflict = postCancel(confirmedBooking.getId(), "20", ApiError.class);
        assertThat(confirmedConflict.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        // 409 Conflict (PENDING but past expiresAt)
        ResponseEntity<ApiError> expiredConflict = postCancel(overduePending.getId(), "20", ApiError.class);
        assertThat(expiredConflict.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        // 400 Bad Request (invalid X-User-Id)
        ResponseEntity<ApiError> badUser = postCancel(activeBooking.getId(), "0", ApiError.class);
        assertThat(badUser.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        assertThat(outboxEventRepository.count()).isZero();
    }

    private <T> ResponseEntity<T> postCancel(UUID bookingId, String userId, Class<T> responseType) {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-User-Id", userId);
        return restTemplate.postForEntity(
                "/api/v1/bookings/" + bookingId + "/cancel",
                new HttpEntity<>(null, headers),
                responseType
        );
    }

    private Booking saveBooking(Long userId, Long showtimeId, BookingStatus status, Instant expiresAt, Long... seatIds) {
        Booking booking = Booking.builder()
                .id(UUID.randomUUID())
                .userId(userId)
                .showtimeId(showtimeId)
                .totalAmount(new BigDecimal("90000.00").multiply(BigDecimal.valueOf(seatIds.length)))
                .status(status)
                .expiresAt(expiresAt)
                .build();
        for (int i = 0; i < seatIds.length; i++) {
            booking.addItem(BookingItem.builder()
                    .showtimeSeatId(seatIds[i])
                    .seatCode("A" + (i + 1))
                    .price(new BigDecimal("90000.00"))
                    .build());
        }
        return bookingRepository.save(booking);
    }

    private List<ConsumerRecord<String, String>> consumeRecords(List<String> topics, int minExpected) {
        Properties props = new Properties();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "test-booking-relay-" + UUID.randomUUID());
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
