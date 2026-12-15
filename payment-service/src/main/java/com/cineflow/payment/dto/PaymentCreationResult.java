package com.cineflow.payment.dto;

public record PaymentCreationResult(
        PaymentResponse payment,
        boolean created
) {
}
