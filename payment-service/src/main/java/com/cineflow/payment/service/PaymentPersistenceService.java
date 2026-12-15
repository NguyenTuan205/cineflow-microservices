package com.cineflow.payment.service;

import com.cineflow.payment.entity.OutboxEvent;
import com.cineflow.payment.entity.Payment;
import com.cineflow.payment.entity.PaymentStatus;
import com.cineflow.payment.repository.OutboxEventRepository;
import com.cineflow.payment.repository.PaymentRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class PaymentPersistenceService {

    private static final Set<PaymentStatus> SETTLED_STATUSES = EnumSet.of(
            PaymentStatus.SUCCESS,
            PaymentStatus.REFUNDED
    );

    private final PaymentRepository paymentRepository;
    private final OutboxEventRepository outboxEventRepository;

    @Transactional(readOnly = true)
    public Optional<Payment> findById(UUID paymentId) {
        return paymentRepository.findById(paymentId);
    }

    @Transactional(readOnly = true)
    public List<Payment> findByBookingIdAndUserIdOrderByCreatedAtDesc(UUID bookingId, Long userId) {
        return paymentRepository.findByBookingIdAndUserIdOrderByCreatedAtDesc(bookingId, userId);
    }

    @Transactional(readOnly = true)
    public Optional<Payment> findByIdempotencyKey(String idempotencyKey) {
        return paymentRepository.findByIdempotencyKey(idempotencyKey);
    }

    @Transactional(readOnly = true)
    public boolean existsSettledPaymentForBooking(UUID bookingId) {
        return paymentRepository.existsByBookingIdAndStatusIn(bookingId, SETTLED_STATUSES);
    }

    @Transactional
    public Payment persistPaymentAndOutbox(Payment payment, OutboxEvent outboxEvent) {
        Payment saved = paymentRepository.saveAndFlush(payment);
        outboxEventRepository.save(outboxEvent);
        return saved;
    }
}
