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

    @Test
    void exposesCanonicalDltSuffixConstant() {
        assertThat(SagaTopics.DLT_SUFFIX).isEqualTo(".dlt");
    }

    @ParameterizedTest
    @CsvSource({
            "booking.confirmed, showtime-service, booking.confirmed.showtime-service.dlt",
            "booking.confirmed, notification-service, booking.confirmed.notification-service.dlt",
            "booking.cancelled, showtime-service, booking.cancelled.showtime-service.dlt",
            "booking.expired, showtime-service, booking.expired.showtime-service.dlt",
            "payment.succeeded, booking-service, payment.succeeded.booking-service.dlt",
            "payment.failed, booking-service, payment.failed.booking-service.dlt",
            "payment.refund_requested, payment-service, payment.refund_requested.payment-service.dlt",
            "payment.refunded, notification-service, payment.refunded.notification-service.dlt"
    })
    void buildsPerServiceDltTopicName(String originalTopic, String groupId, String expectedDltTopic) {
        assertThat(SagaTopics.dltTopic(originalTopic, groupId)).isEqualTo(expectedDltTopic);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "\t"})
    void rejectsNullOrBlankTopicWhenBuildingDltTopic(String invalidTopic) {
        assertThatThrownBy(() -> SagaTopics.dltTopic(invalidTopic, "booking-service"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "\t"})
    void rejectsNullOrBlankGroupIdWhenBuildingDltTopic(String invalidGroupId) {
        assertThatThrownBy(() -> SagaTopics.dltTopic(SagaTopics.BOOKING_CONFIRMED, invalidGroupId))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
