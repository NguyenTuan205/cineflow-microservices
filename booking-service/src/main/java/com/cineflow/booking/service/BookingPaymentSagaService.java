package com.cineflow.booking.service;

import com.cineflow.booking.entity.Booking;
import com.cineflow.booking.entity.BookingItem;
import com.cineflow.booking.entity.BookingStatus;
import com.cineflow.booking.repository.BookingRepository;
import com.cineflow.common.event.BookingConfirmedEvent;
import com.cineflow.common.event.BookingExpiredEvent;
import com.cineflow.common.event.NonRetryableEventException;
import com.cineflow.common.event.PaymentFailedEvent;
import com.cineflow.common.event.PaymentRefundRequestedEvent;
import com.cineflow.common.event.PaymentSucceededEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class BookingPaymentSagaService {

    private static final String EVENT_TYPE_BOOKING_CONFIRMED = "BOOKING_CONFIRMED";
    private static final String EVENT_TYPE_BOOKING_EXPIRED = "BOOKING_EXPIRED";
    private static final String EVENT_TYPE_PAYMENT_REFUND_REQUESTED = "PAYMENT_REFUND_REQUESTED";

    private static final String REASON_BOOKING_NOT_FOUND = "BOOKING_NOT_FOUND";
    private static final String REASON_PAYMENT_MISMATCH = "PAYMENT_MISMATCH";
    private static final String REASON_LATE_PAYMENT = "LATE_PAYMENT";

    private final BookingRepository bookingRepository;
    private final BookingOutboxWriter bookingOutboxWriter;

    @Transactional
    public void handlePaymentSucceeded(PaymentSucceededEvent event) {
        if (event.bookingId() == null) {
            throw new NonRetryableEventException("Incomplete payment.succeeded payload: missing bookingId");
        }

        Instant now = Instant.now();
        Optional<Booking> optionalBooking = bookingRepository.findByIdForUpdate(event.bookingId());
        if (optionalBooking.isEmpty()) {
            log.warn("Booking not found for payment.succeeded bookingId={} paymentId={}; requesting refund",
                    event.bookingId(), event.paymentId());
            recordRefundRequested(event, REASON_BOOKING_NOT_FOUND, now);
            return;
        }

        Booking booking = optionalBooking.get();
        if (booking.getStatus() == BookingStatus.CONFIRMED) {
            log.info("Ignoring duplicate payment.succeeded for already CONFIRMED bookingId={} paymentId={}",
                    booking.getId(), event.paymentId());
            return;
        }

        if (isPaymentMismatched(booking, event)) {
            log.warn("Payment mismatch for bookingId={} paymentId={}: expected userId={} amount={}, got userId={} amount={}; requesting refund",
                    booking.getId(), event.paymentId(),
                    booking.getUserId(), booking.getTotalAmount(),
                    event.userId(), event.amount());
            recordRefundRequested(event, REASON_PAYMENT_MISMATCH, now);
            return;
        }

        if (booking.getStatus() == BookingStatus.PENDING) {
            if (!now.isAfter(booking.getExpiresAt())) {
                confirmBooking(booking, now);
            } else {
                expireOverdueBookingAndRequestRefund(booking, event, now);
            }
            return;
        }

        // EXPIRED or CANCELLED -> Late Payment
        log.warn("Late payment received for bookingId={} in status={} paymentId={}; requesting refund",
                booking.getId(), booking.getStatus(), event.paymentId());
        recordRefundRequested(event, REASON_LATE_PAYMENT, now);
    }

    public void handlePaymentFailed(PaymentFailedEvent event) {
        if (event.bookingId() == null) {
            throw new NonRetryableEventException("Incomplete payment.failed payload: missing bookingId");
        }
        // Per ADR-0004: keep Booking in PENDING so the customer can retry payment within the remaining Seat Hold window.
        log.info("Payment failed for bookingId={} paymentId={} userId={} reason={}; keeping booking PENDING",
                event.bookingId(), event.paymentId(), event.userId(), event.failureReason());
    }

    private boolean isPaymentMismatched(Booking booking, PaymentSucceededEvent event) {
        boolean userMismatch = event.userId() == null || !booking.getUserId().equals(event.userId());
        boolean amountMismatch = event.amount() == null || booking.getTotalAmount().compareTo(event.amount()) != 0;
        return userMismatch || amountMismatch;
    }

    private void confirmBooking(Booking booking, Instant now) {
        booking.setStatus(BookingStatus.CONFIRMED);
        bookingRepository.save(booking);

        List<BookingItem> items = booking.getItems();
        List<Long> showtimeSeatIds = items.stream()
                .map(BookingItem::getShowtimeSeatId)
                .toList();
        List<String> seatCodes = items.stream()
                .map(BookingItem::getSeatCode)
                .toList();

        UUID eventId = UUID.randomUUID();
        BookingConfirmedEvent confirmedEvent = new BookingConfirmedEvent(
                eventId,
                booking.getId(),
                booking.getShowtimeId(),
                booking.getUserId(),
                showtimeSeatIds,
                seatCodes,
                booking.getTotalAmount(),
                now
        );
        bookingOutboxWriter.record(eventId, booking.getId(), EVENT_TYPE_BOOKING_CONFIRMED, confirmedEvent, now);
        log.info("Confirmed bookingId={} showtimeId={} seats={}", booking.getId(), booking.getShowtimeId(), seatCodes);
    }

    private void expireOverdueBookingAndRequestRefund(Booking booking, PaymentSucceededEvent event, Instant now) {
        booking.setStatus(BookingStatus.EXPIRED);
        bookingRepository.save(booking);

        List<Long> showtimeSeatIds = booking.getItems().stream()
                .map(BookingItem::getShowtimeSeatId)
                .toList();

        UUID expiredEventId = UUID.randomUUID();
        BookingExpiredEvent expiredEvent = new BookingExpiredEvent(
                expiredEventId,
                booking.getId(),
                booking.getShowtimeId(),
                booking.getUserId(),
                showtimeSeatIds,
                now
        );
        bookingOutboxWriter.record(expiredEventId, booking.getId(), EVENT_TYPE_BOOKING_EXPIRED, expiredEvent, now);
        recordRefundRequested(event, REASON_LATE_PAYMENT, now);
        log.warn("Late payment arrived for overdue PENDING bookingId={} paymentId={}; transitioned to EXPIRED and requested refund",
                booking.getId(), event.paymentId());
    }

    private void recordRefundRequested(PaymentSucceededEvent event, String reason, Instant now) {
        UUID refundEventId = UUID.randomUUID();
        PaymentRefundRequestedEvent refundEvent = new PaymentRefundRequestedEvent(
                refundEventId,
                event.paymentId(),
                event.bookingId(),
                event.userId(),
                event.amount(),
                reason,
                now
        );
        bookingOutboxWriter.record(
                refundEventId,
                event.bookingId(),
                EVENT_TYPE_PAYMENT_REFUND_REQUESTED,
                refundEvent,
                now
        );
    }
}
