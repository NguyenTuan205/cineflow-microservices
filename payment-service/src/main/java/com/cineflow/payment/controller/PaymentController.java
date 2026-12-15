package com.cineflow.payment.controller;

import com.cineflow.payment.dto.CreatePaymentRequest;
import com.cineflow.payment.dto.PaymentCreationResult;
import com.cineflow.payment.dto.PaymentResponse;
import com.cineflow.payment.service.PaymentService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/payments")
@RequiredArgsConstructor
public class PaymentController {

    private final PaymentService paymentService;

    @PostMapping
    public ResponseEntity<PaymentResponse> createPayment(
            @RequestHeader("X-User-Id") Long userId,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody CreatePaymentRequest request
    ) {
        PaymentCreationResult result = paymentService.createPayment(userId, idempotencyKey, request);
        HttpStatus status = result.created() ? HttpStatus.CREATED : HttpStatus.OK;
        return ResponseEntity.status(status).body(result.payment());
    }

    @GetMapping("/{paymentId}")
    public PaymentResponse getPayment(
            @RequestHeader("X-User-Id") Long userId,
            @PathVariable UUID paymentId
    ) {
        return paymentService.getPaymentById(userId, paymentId);
    }

    @GetMapping
    public List<PaymentResponse> listPaymentsByBooking(
            @RequestHeader("X-User-Id") Long userId,
            @RequestParam UUID bookingId
    ) {
        return paymentService.getPaymentsByBookingId(userId, bookingId);
    }
}
