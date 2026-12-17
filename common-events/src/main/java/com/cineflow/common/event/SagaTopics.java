package com.cineflow.common.event;

import java.util.Map;

public final class SagaTopics {

    public static final String BOOKING_CONFIRMED = "booking.confirmed";
    public static final String BOOKING_CANCELLED = "booking.cancelled";
    public static final String BOOKING_EXPIRED = "booking.expired";
    public static final String PAYMENT_SUCCEEDED = "payment.succeeded";
    public static final String PAYMENT_FAILED = "payment.failed";
    public static final String PAYMENT_REFUND_REQUESTED = "payment.refund_requested";
    public static final String PAYMENT_REFUNDED = "payment.refunded";
    public static final String DLT_SUFFIX = ".dlt";

    private static final Map<String, String> EVENT_TYPE_TO_TOPIC = Map.of(
            "BOOKING_CONFIRMED", BOOKING_CONFIRMED,
            "BOOKING_CANCELLED", BOOKING_CANCELLED,
            "BOOKING_EXPIRED", BOOKING_EXPIRED,
            "PAYMENT_SUCCEEDED", PAYMENT_SUCCEEDED,
            "PAYMENT_FAILED", PAYMENT_FAILED,
            "PAYMENT_REFUND_REQUESTED", PAYMENT_REFUND_REQUESTED,
            "PAYMENT_REFUNDED", PAYMENT_REFUNDED
    );

    private SagaTopics() {
    }

    public static String resolveTopic(String eventType) {
        if (eventType == null) {
            throw new IllegalArgumentException("Unknown outbox event type: null");
        }
        String topic = EVENT_TYPE_TO_TOPIC.get(eventType);
        if (topic == null) {
            throw new IllegalArgumentException("Unknown outbox event type: " + eventType);
        }
        return topic;
    }

    public static String dltTopic(String originalTopic, String groupId) {
        if (originalTopic == null || originalTopic.isBlank()) {
            throw new IllegalArgumentException("Original topic must not be null or blank");
        }
        if (groupId == null || groupId.isBlank()) {
            throw new IllegalArgumentException("Consumer groupId must not be null or blank");
        }
        return originalTopic + "." + groupId + DLT_SUFFIX;
    }
}
