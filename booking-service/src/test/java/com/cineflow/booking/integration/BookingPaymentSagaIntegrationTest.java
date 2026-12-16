package com.cineflow.booking.integration;

import com.cineflow.booking.entity.Booking;
import com.cineflow.booking.entity.BookingItem;
import com.cineflow.booking.entity.BookingStatus;
import com.cineflow.booking.entity.OutboxEvent;
import com.cineflow.booking.messaging.BookingOutboxRelayService;
import com.cineflow.booking.repository.BookingRepository;
import com.cineflow.booking.repository.OutboxEventRepository;
import com.cineflow.common.event.BookingConfirmedEvent;
import com.cineflow.common.event.BookingExpiredEvent;
import com.cineflow.common.event.PaymentFailedEvent;
import com.cineflow.common.event.PaymentRefundRequestedEvent;
import com.cineflow.common.event.PaymentSucceededEvent;
import com.cineflow.common.event.SagaTopics;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.KafkaTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;

class BookingPaymentSagaIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private KafkaTemplate<String, String> kafkaTemplate;

    @Autowired
    private BookingRepository bookingRepository;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private BookingOutboxRelayService bookingOutboxRelayService;

    @Autowired
    private ObjectMapper objectMapper;

    @BeforeEach
    void resetState() {
        outboxEventRepository.deleteAll();
        bookingRepository.deleteAll();
    }

    @Test
    void shouldConfirmValidPendingBookingAndIgnoreDuplicatePaymentSucceeded() throws Exception {
        Instant now = Instant.now();
        Booking booking = saveBooking(10L, 100L, BookingStatus.PENDING, now.plusSeconds(300), 1001L, 1002L);
        UUID paymentId = UUID.randomUUID();

        PaymentSucceededEvent succeeded = new PaymentSucceededEvent(
                UUID.randomUUID(),
                paymentId,
                booking.getId(),
                10L,
                new BigDecimal("180000.00"),
                now
        );
        send(SagaTopics.PAYMENT_SUCCEEDED, booking.getId().toString(), objectMapper.writeValueAsString(succeeded));

        awaitUntil(() -> bookingRepository.findById(booking.getId())
                .map(b -> b.getStatus() == BookingStatus.CONFIRMED)
                .orElse(false), 10_000L);

        // Send duplicate payment.succeeded + malformed JSON + a sentinel booking to verify no duplicate outbox and no stall
        send(SagaTopics.PAYMENT_SUCCEEDED, booking.getId().toString(), objectMapper.writeValueAsString(succeeded));
        send(SagaTopics.PAYMENT_SUCCEEDED, booking.getId().toString(), "{invalid-json");
        send(SagaTopics.PAYMENT_SUCCEEDED, booking.getId().toString(), "null");

        Booking sentinel = saveBooking(11L, 100L, BookingStatus.PENDING, now.plusSeconds(300), 1003L);
        PaymentSucceededEvent sentinelEvent = new PaymentSucceededEvent(
                UUID.randomUUID(),
                UUID.randomUUID(),
                sentinel.getId(),
                11L,
                new BigDecimal("90000.00"),
                now
        );
        send(SagaTopics.PAYMENT_SUCCEEDED, sentinel.getId().toString(), objectMapper.writeValueAsString(sentinelEvent));

        awaitUntil(() -> bookingRepository.findById(sentinel.getId())
                .map(b -> b.getStatus() == BookingStatus.CONFIRMED)
                .orElse(false), 10_000L);

        List<OutboxEvent> confirmedOutbox = outboxEventRepository.findAll().stream()
                .filter(e -> e.getAggregateId().equals(booking.getId().toString()) && "BOOKING_CONFIRMED".equals(e.getEventType()))
                .toList();
        assertThat(confirmedOutbox).hasSize(1);

        BookingConfirmedEvent confirmedPayload = objectMapper.readValue(
                confirmedOutbox.get(0).getPayload(),
                BookingConfirmedEvent.class
        );
        assertThat(confirmedPayload.bookingId()).isEqualTo(booking.getId());
        assertThat(confirmedPayload.showtimeId()).isEqualTo(100L);
        assertThat(confirmedPayload.userId()).isEqualTo(10L);
        assertThat(confirmedPayload.showtimeSeatIds()).containsExactlyInAnyOrder(1001L, 1002L);
        assertThat(confirmedPayload.seatCodes()).containsExactlyInAnyOrder("A1", "A2");
        assertThat(confirmedPayload.totalAmount()).isEqualByComparingTo("180000.00");

        assertThat(bookingOutboxRelayService.relayPendingEvents()).isEqualTo(2);
    }

    @Test
    void shouldKeepBookingPendingOnPaymentFailedPerAdr0004() throws Exception {
        Instant now = Instant.now();
        Booking booking = saveBooking(20L, 200L, BookingStatus.PENDING, now.plusSeconds(300), 2001L);

        PaymentFailedEvent failedEvent = new PaymentFailedEvent(
                UUID.randomUUID(),
                UUID.randomUUID(),
                booking.getId(),
                20L,
                new BigDecimal("90000.00"),
                "MOCK_PAYMENT_DECLINED",
                now
        );
        send(SagaTopics.PAYMENT_FAILED, booking.getId().toString(), objectMapper.writeValueAsString(failedEvent));

        // Send a subsequent valid payment.succeeded to confirm the booking is still PENDING and retryable
        PaymentSucceededEvent retrySuccess = new PaymentSucceededEvent(
                UUID.randomUUID(),
                UUID.randomUUID(),
                booking.getId(),
                20L,
                new BigDecimal("90000.00"),
                now
        );
        send(SagaTopics.PAYMENT_SUCCEEDED, booking.getId().toString(), objectMapper.writeValueAsString(retrySuccess));

        awaitUntil(() -> bookingRepository.findById(booking.getId())
                .map(b -> b.getStatus() == BookingStatus.CONFIRMED)
                .orElse(false), 10_000L);

        assertThat(outboxEventRepository.findAll())
                .noneMatch(e -> "BOOKING_CANCELLED".equals(e.getEventType()));
    }

    @Test
    void shouldEmitRefundRequestedForLatePaymentsMissingBookingAndPaymentMismatch() throws Exception {
        Instant now = Instant.now();
        Booking expiredBooking = saveBooking(30L, 300L, BookingStatus.EXPIRED, now.minusSeconds(120), 3001L);
        Booking cancelledBooking = saveBooking(31L, 300L, BookingStatus.CANCELLED, now.plusSeconds(120), 3002L);
        Booking overduePendingBooking = saveBooking(32L, 300L, BookingStatus.PENDING, now.minusSeconds(10), 3003L);
        Booking mismatchBooking = saveBooking(33L, 300L, BookingStatus.PENDING, now.plusSeconds(300), 3004L);
        UUID missingBookingId = UUID.randomUUID();

        // 1. Late payment on EXPIRED
        sendSucceeded(expiredBooking.getId(), 30L, new BigDecimal("90000.00"), now);
        // 2. Late payment on CANCELLED
        sendSucceeded(cancelledBooking.getId(), 31L, new BigDecimal("90000.00"), now);
        // 3. Late payment on overdue PENDING (past expiresAt)
        sendSucceeded(overduePendingBooking.getId(), 32L, new BigDecimal("90000.00"), now);
        // 4. Mismatch userId on valid PENDING
        sendSucceeded(mismatchBooking.getId(), 999L, new BigDecimal("90000.00"), now);
        // 5. Mismatch amount on valid PENDING
        sendSucceeded(mismatchBooking.getId(), 33L, new BigDecimal("1000.00"), now);
        // 6. Missing booking
        sendSucceeded(missingBookingId, 34L, new BigDecimal("90000.00"), now);

        awaitUntil(() -> outboxEventRepository.findAll().stream()
                .filter(e -> "PAYMENT_REFUND_REQUESTED".equals(e.getEventType()))
                .count() == 6, 10_000L);

        // Overdue PENDING must transition to EXPIRED + emit BOOKING_EXPIRED
        assertThat(bookingRepository.findById(overduePendingBooking.getId()).orElseThrow().getStatus())
                .isEqualTo(BookingStatus.EXPIRED);
        List<OutboxEvent> expiredOutbox = outboxEventRepository.findAll().stream()
                .filter(e -> e.getAggregateId().equals(overduePendingBooking.getId().toString())
                        && "BOOKING_EXPIRED".equals(e.getEventType()))
                .toList();
        assertThat(expiredOutbox).hasSize(1);
        BookingExpiredEvent expiredPayload = objectMapper.readValue(expiredOutbox.get(0).getPayload(), BookingExpiredEvent.class);
        assertThat(expiredPayload.showtimeSeatIds()).containsExactly(3003L);

        // Valid PENDING booking with mismatched payments remains PENDING
        assertThat(bookingRepository.findById(mismatchBooking.getId()).orElseThrow().getStatus())
                .isEqualTo(BookingStatus.PENDING);

        List<PaymentRefundRequestedEvent> refundEvents = outboxEventRepository.findAll().stream()
                .filter(e -> "PAYMENT_REFUND_REQUESTED".equals(e.getEventType()))
                .map(e -> {
                    try {
                        return objectMapper.readValue(e.getPayload(), PaymentRefundRequestedEvent.class);
                    } catch (Exception ex) {
                        throw new RuntimeException(ex);
                    }
                })
                .toList();

        assertThat(refundEvents)
                .filteredOn(e -> e.bookingId().equals(expiredBooking.getId()))
                .singleElement()
                .extracting(PaymentRefundRequestedEvent::reason)
                .isEqualTo("LATE_PAYMENT");

        assertThat(refundEvents)
                .filteredOn(e -> e.bookingId().equals(cancelledBooking.getId()))
                .singleElement()
                .extracting(PaymentRefundRequestedEvent::reason)
                .isEqualTo("LATE_PAYMENT");

        assertThat(refundEvents)
                .filteredOn(e -> e.bookingId().equals(overduePendingBooking.getId()))
                .singleElement()
                .extracting(PaymentRefundRequestedEvent::reason)
                .isEqualTo("LATE_PAYMENT");

        assertThat(refundEvents)
                .filteredOn(e -> e.bookingId().equals(mismatchBooking.getId()))
                .hasSize(2)
                .allMatch(e -> "PAYMENT_MISMATCH".equals(e.reason()));

        assertThat(refundEvents)
                .filteredOn(e -> e.bookingId().equals(missingBookingId))
                .singleElement()
                .extracting(PaymentRefundRequestedEvent::reason)
                .isEqualTo("BOOKING_NOT_FOUND");
    }

    private void sendSucceeded(UUID bookingId, Long userId, BigDecimal amount, Instant occurredAt) throws Exception {
        PaymentSucceededEvent event = new PaymentSucceededEvent(
                UUID.randomUUID(),
                UUID.randomUUID(),
                bookingId,
                userId,
                amount,
                occurredAt
        );
        send(SagaTopics.PAYMENT_SUCCEEDED, bookingId.toString(), objectMapper.writeValueAsString(event));
    }

    private void send(String topic, String key, String payload) throws Exception {
        kafkaTemplate.send(topic, key, payload).get(5, TimeUnit.SECONDS);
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
