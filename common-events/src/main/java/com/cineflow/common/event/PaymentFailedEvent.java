package com.cineflow.common.event;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record PaymentFailedEvent(
        UUID eventId,
        UUID paymentId,
        UUID bookingId,
        Long userId,
        BigDecimal amount,
        String failureReason,
        Instant occurredAt
) {
}
