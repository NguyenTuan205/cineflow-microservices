package com.cineflow.common.event;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SagaTopicsTest {

    @ParameterizedTest
    @CsvSource({
            "BOOKING_CONFIRMED, booking.confirmed",
            "BOOKING_CANCELLED, booking.cancelled",
            "BOOKING_EXPIRED, booking.expired",
            "PAYMENT_SUCCEEDED, payment.succeeded",
            "PAYMENT_FAILED, payment.failed",
            "PAYMENT_REFUND_REQUESTED, payment.refund_requested",
            "PAYMENT_REFUNDED, payment.refunded"
    })
    void resolvesKnownOutboxEventTypesToCanonicalKafkaTopics(String eventType, String expectedTopic) {
        assertThat(SagaTopics.resolveTopic(eventType)).isEqualTo(expectedTopic);
    }

    @Test
    void exposesCanonicalKafkaTopicConstants() {
        assertThat(SagaTopics.BOOKING_CONFIRMED).isEqualTo("booking.confirmed");
        assertThat(SagaTopics.BOOKING_CANCELLED).isEqualTo("booking.cancelled");
        assertThat(SagaTopics.BOOKING_EXPIRED).isEqualTo("booking.expired");
        assertThat(SagaTopics.PAYMENT_SUCCEEDED).isEqualTo("payment.succeeded");
        assertThat(SagaTopics.PAYMENT_FAILED).isEqualTo("payment.failed");
        assertThat(SagaTopics.PAYMENT_REFUND_REQUESTED).isEqualTo("payment.refund_requested");
        assertThat(SagaTopics.PAYMENT_REFUNDED).isEqualTo("payment.refunded");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "UNKNOWN_EVENT", "booking.confirmed"})
    void rejectsUnknownOrBlankOutboxEventTypes(String invalidEventType) {
        assertThatThrownBy(() -> SagaTopics.resolveTopic(invalidEventType))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unknown outbox event type");
    }
}
