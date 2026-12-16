package com.cineflow.common.event;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class SagaEventSerializationTest {

    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    }

    @Test
    void roundTripsBookingConfirmedEventAsJson() throws Exception {
        UUID eventId = UUID.fromString("11111111-1111-1111-1111-111111111111");
        UUID bookingId = UUID.fromString("22222222-2222-2222-2222-222222222222");
        Instant confirmedAt = Instant.parse("2026-12-16T09:00:00Z");

        BookingConfirmedEvent event = new BookingConfirmedEvent(
                eventId,
                bookingId,
                42L,
                7L,
                List.of(101L, 102L),
                List.of("A1", "A2"),
                new BigDecimal("180000.00"),
                confirmedAt
        );

        String json = objectMapper.writeValueAsString(event);
        JsonNode tree = objectMapper.readTree(json);

        assertThat(tree.get("eventId").asText()).isEqualTo(eventId.toString());
        assertThat(tree.get("bookingId").asText()).isEqualTo(bookingId.toString());
        assertThat(tree.get("showtimeId").asLong()).isEqualTo(42L);
        assertThat(tree.get("userId").asLong()).isEqualTo(7L);
        assertThat(tree.get("showtimeSeatIds")).hasSize(2);
        assertThat(tree.get("seatCodes")).hasSize(2);
        assertThat(tree.get("totalAmount").decimalValue()).isEqualByComparingTo("180000.00");
        assertThat(tree.get("confirmedAt").asText()).isEqualTo("2026-12-16T09:00:00Z");

        BookingConfirmedEvent deserialized = objectMapper.readValue(json, BookingConfirmedEvent.class);
        assertThat(deserialized).isEqualTo(event);
    }

    @Test
    void roundTripsBookingCancelledEventAsJson() throws Exception {
        UUID eventId = UUID.fromString("33333333-3333-3333-3333-333333333333");
        UUID bookingId = UUID.fromString("44444444-4444-4444-4444-444444444444");
        Instant cancelledAt = Instant.parse("2026-12-16T09:05:00Z");

        BookingCancelledEvent event = new BookingCancelledEvent(
                eventId,
                bookingId,
                42L,
                7L,
                List.of(101L, 102L),
                "USER_CANCELLED",
                cancelledAt
        );

        String json = objectMapper.writeValueAsString(event);
        JsonNode tree = objectMapper.readTree(json);

        assertThat(tree.get("eventId").asText()).isEqualTo(eventId.toString());
        assertThat(tree.get("bookingId").asText()).isEqualTo(bookingId.toString());
        assertThat(tree.get("showtimeId").asLong()).isEqualTo(42L);
        assertThat(tree.get("userId").asLong()).isEqualTo(7L);
        assertThat(tree.get("showtimeSeatIds")).hasSize(2);
        assertThat(tree.get("reason").asText()).isEqualTo("USER_CANCELLED");
        assertThat(tree.get("cancelledAt").asText()).isEqualTo("2026-12-16T09:05:00Z");

        BookingCancelledEvent deserialized = objectMapper.readValue(json, BookingCancelledEvent.class);
        assertThat(deserialized).isEqualTo(event);
    }

    @Test
    void roundTripsPaymentRefundRequestedEventAsJson() throws Exception {
        UUID eventId = UUID.fromString("55555555-5555-5555-5555-555555555555");
        UUID paymentId = UUID.fromString("66666666-6666-6666-6666-666666666666");
        UUID bookingId = UUID.fromString("77777777-7777-7777-7777-777777777777");
        Instant occurredAt = Instant.parse("2026-12-16T09:10:01Z");

        PaymentRefundRequestedEvent event = new PaymentRefundRequestedEvent(
                eventId,
                paymentId,
                bookingId,
                7L,
                new BigDecimal("180000.00"),
                "LATE_PAYMENT",
                occurredAt
        );

        String json = objectMapper.writeValueAsString(event);
        JsonNode tree = objectMapper.readTree(json);

        assertThat(tree.get("eventId").asText()).isEqualTo(eventId.toString());
        assertThat(tree.get("paymentId").asText()).isEqualTo(paymentId.toString());
        assertThat(tree.get("bookingId").asText()).isEqualTo(bookingId.toString());
        assertThat(tree.get("userId").asLong()).isEqualTo(7L);
        assertThat(tree.get("amount").decimalValue()).isEqualByComparingTo("180000.00");
        assertThat(tree.get("reason").asText()).isEqualTo("LATE_PAYMENT");
        assertThat(tree.get("occurredAt").asText()).isEqualTo("2026-12-16T09:10:01Z");

        PaymentRefundRequestedEvent deserialized = objectMapper.readValue(json, PaymentRefundRequestedEvent.class);
        assertThat(deserialized).isEqualTo(event);
    }

    @Test
    void roundTripsPaymentRefundedEventAsJson() throws Exception {
        UUID eventId = UUID.fromString("88888888-8888-8888-8888-888888888888");
        UUID paymentId = UUID.fromString("99999999-9999-9999-9999-999999999999");
        UUID bookingId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
        Instant refundedAt = Instant.parse("2026-12-16T09:10:05Z");

        PaymentRefundedEvent event = new PaymentRefundedEvent(
                eventId,
                paymentId,
                bookingId,
                7L,
                new BigDecimal("180000.00"),
                "LATE_PAYMENT",
                refundedAt
        );

        String json = objectMapper.writeValueAsString(event);
        JsonNode tree = objectMapper.readTree(json);

        assertThat(tree.get("eventId").asText()).isEqualTo(eventId.toString());
        assertThat(tree.get("paymentId").asText()).isEqualTo(paymentId.toString());
        assertThat(tree.get("bookingId").asText()).isEqualTo(bookingId.toString());
        assertThat(tree.get("userId").asLong()).isEqualTo(7L);
        assertThat(tree.get("amount").decimalValue()).isEqualByComparingTo("180000.00");
        assertThat(tree.get("reason").asText()).isEqualTo("LATE_PAYMENT");
        assertThat(tree.get("refundedAt").asText()).isEqualTo("2026-12-16T09:10:05Z");

        PaymentRefundedEvent deserialized = objectMapper.readValue(json, PaymentRefundedEvent.class);
        assertThat(deserialized).isEqualTo(event);
    }
}
