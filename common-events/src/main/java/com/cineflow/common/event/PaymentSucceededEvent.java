package com.cineflow.common.event;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record PaymentSucceededEvent(
        UUID eventId,
        UUID paymentId,
        UUID bookingId,
        Long userId,
        BigDecimal amount,
        Instant occurredAt
) {
}
