package com.cineflow.notification.dto;

import java.time.Instant;
import java.util.UUID;

public record NotificationRecord(
        UUID eventId,
        NotificationType type,
        UUID bookingId,
        Long userId,
        String ticketCode,
        String message,
        Instant createdAt
) {
}
