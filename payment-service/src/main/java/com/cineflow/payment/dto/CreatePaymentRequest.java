package com.cineflow.payment.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.UUID;

public record CreatePaymentRequest(
        @NotNull(message = "bookingId is required")
        UUID bookingId,

        @NotNull(message = "amount is required")
        @DecimalMin(value = "0.01", message = "amount must be greater than 0")
        @Digits(integer = 10, fraction = 2, message = "amount must have at most 10 integer digits and 2 decimal places")
        BigDecimal amount,

        MockPaymentOutcome simulateOutcome,

        @Size(max = 255, message = "failureReason must be at most 255 characters")
        String failureReason
) {
}
