package com.cineflow.notification.service;

import com.cineflow.common.event.BookingCancelledEvent;
import com.cineflow.common.event.BookingConfirmedEvent;
import com.cineflow.common.event.NonRetryableEventException;
import com.cineflow.common.event.PaymentRefundedEvent;
import com.cineflow.notification.dto.NotificationRecord;
import com.cineflow.notification.dto.NotificationType;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class NotificationService {

    private static final String TICKET_PREFIX = "CINEFLOW-";

    private final InMemoryNotificationStore notificationStore;

    public void handleBookingConfirmed(BookingConfirmedEvent event) {
        if (event.bookingId() == null) {
            throw new NonRetryableEventException("Incomplete booking.confirmed payload: missing bookingId");
        }
        String ticketCode = TICKET_PREFIX + event.bookingId();
        String seats = event.seatCodes() != null ? String.join(", ", event.seatCodes()) : "";
        String message = String.format(
                "Ticket issued (%s) for showtime %s, seats [%s], total %s",
                ticketCode,
                event.showtimeId(),
                seats,
                event.totalAmount()
        );
        Instant createdAt = event.confirmedAt() != null ? event.confirmedAt() : Instant.now();

        NotificationRecord record = new NotificationRecord(
                event.eventId(),
                NotificationType.TICKET_ISSUED,
                event.bookingId(),
                event.userId(),
                ticketCode,
                message,
                createdAt
        );
        if (notificationStore.add(record)) {
            log.info("Issued mock QR ticket code={} bookingId={} userId={} showtimeId={} seats={}",
                    ticketCode, event.bookingId(), event.userId(), event.showtimeId(), seats);
        }
    }

    public void handleBookingCancelled(BookingCancelledEvent event) {
        if (event.bookingId() == null) {
            throw new NonRetryableEventException("Incomplete booking.cancelled payload: missing bookingId");
        }
        String message = String.format(
                "Booking %s cancelled (reason: %s)",
                event.bookingId(),
                event.reason()
        );
        Instant createdAt = event.cancelledAt() != null ? event.cancelledAt() : Instant.now();

        NotificationRecord record = new NotificationRecord(
                event.eventId(),
                NotificationType.BOOKING_CANCELLED,
                event.bookingId(),
                event.userId(),
                null,
                message,
                createdAt
        );
        if (notificationStore.add(record)) {
            log.info("Sent cancellation notice bookingId={} userId={} reason={}",
                    event.bookingId(), event.userId(), event.reason());
        }
    }

    public void handlePaymentRefunded(PaymentRefundedEvent event) {
        if (event.bookingId() == null || event.paymentId() == null) {
            throw new NonRetryableEventException("Incomplete payment.refunded payload: missing bookingId or paymentId");
        }
        String message = String.format(
                "Payment %s refunded (%s) for booking %s (reason: %s)",
                event.paymentId(),
                event.amount(),
                event.bookingId(),
                event.reason()
        );
        Instant createdAt = event.refundedAt() != null ? event.refundedAt() : Instant.now();

        NotificationRecord record = new NotificationRecord(
                event.eventId(),
                NotificationType.PAYMENT_REFUNDED,
                event.bookingId(),
                event.userId(),
                null,
                message,
                createdAt
        );
        if (notificationStore.add(record)) {
            log.info("Sent refund notice paymentId={} bookingId={} userId={} amount={} reason={}",
                    event.paymentId(), event.bookingId(), event.userId(), event.amount(), event.reason());
        }
    }

    public List<NotificationRecord> getNotifications(UUID bookingId, Long userId) {
        return notificationStore.find(bookingId, userId);
    }
}
