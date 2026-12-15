package com.cineflow.payment.dto;

import com.cineflow.payment.config.TimeZoneConfig;
import com.cineflow.payment.entity.Payment;
import com.cineflow.payment.entity.PaymentStatus;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

public record PaymentResponse(
        UUID paymentId,
        UUID bookingId,
        Long userId,
        String idempotencyKey,
        BigDecimal amount,
        PaymentStatus status,
        String failureReason,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
) {
    public static PaymentResponse from(Payment payment) {
        return new PaymentResponse(
                payment.getId(),
                payment.getBookingId(),
                payment.getUserId(),
                payment.getIdempotencyKey(),
                payment.getAmount(),
                payment.getStatus(),
                payment.getFailureReason(),
                TimeZoneConfig.toVietnamTime(payment.getCreatedAt()),
                TimeZoneConfig.toVietnamTime(payment.getUpdatedAt())
        );
    }
}
