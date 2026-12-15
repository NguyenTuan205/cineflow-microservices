package com.cineflow.payment.repository;

import com.cineflow.payment.entity.Payment;
import com.cineflow.payment.entity.PaymentStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PaymentRepository extends JpaRepository<Payment, UUID> {

    Optional<Payment> findByIdempotencyKey(String idempotencyKey);

    boolean existsByBookingIdAndStatusIn(UUID bookingId, Collection<PaymentStatus> statuses);

    List<Payment> findByBookingIdAndUserIdOrderByCreatedAtDesc(UUID bookingId, Long userId);
}
