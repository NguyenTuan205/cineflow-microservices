package com.cineflow.e2e;

import com.cineflow.booking.service.BookingExpiryService;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

class PaymentFailureCancelAndLatePaymentE2ETest extends AbstractE2ETest {

    @Test
    void shouldKeepBookingPendingOnFailedPaymentAndReleaseSeatsOnCancel() {
        String adminToken = loginAsAdmin();
        ShowtimeSetup showtime = createShowtimeWithSeats(adminToken, new BigDecimal("100000.00"));
        List<Long> selectedSeats = showtime.seatIds().subList(0, 2);

        AuthSession customer = registerAndLoginCustomer("e2e-cancel");

        HttpResult bookingRes = postJson(
                gatewayUrl("/api/v1/bookings"),
                Map.of("showtimeId", showtime.showtimeId(), "seatIds", selectedSeats),
                customer.token(),
                Map.of()
        );
        assertThat(bookingRes.status()).isEqualTo(201);
        UUID bookingId = UUID.fromString(bookingRes.json().get("bookingId").asText());

        HttpResult failedPaymentRes = postJson(
                gatewayUrl("/api/v1/payments"),
                Map.of(
                        "bookingId", bookingId.toString(),
                        "amount", new BigDecimal("200000.00"),
                        "simulateOutcome", "FAILED",
                        "failureReason", "Insufficient funds"
                ),
                customer.token(),
                Map.of("Idempotency-Key", UUID.randomUUID().toString())
        );
        assertThat(failedPaymentRes.status()).isEqualTo(201);
        assertThat(failedPaymentRes.json().get("status").asText()).isEqualTo("FAILED");

        // Per ADR-0004, FAILED payment keeps Booking PENDING and Showtime Seats LOCKED for retry
        await().during(Duration.ofSeconds(1)).atMost(Duration.ofSeconds(3)).untilAsserted(() -> {
            HttpResult bookingCheck = getJson(gatewayUrl("/api/v1/bookings/" + bookingId), customer.token());
            assertThat(bookingCheck.status()).isEqualTo(200);
            assertThat(bookingCheck.json().get("status").asText()).isEqualTo("PENDING");
            assertSeatsStatus(showtime.showtimeId(), selectedSeats, "LOCKED");
        });

        HttpResult cancelRes = postJson(
                gatewayUrl("/api/v1/bookings/" + bookingId + "/cancel"),
                Map.of(),
                customer.token(),
                Map.of()
        );
        assertThat(cancelRes.status()).isEqualTo(200);
        assertThat(cancelRes.json().get("status").asText()).isEqualTo("CANCELLED");

        await().atMost(Duration.ofSeconds(15)).pollInterval(Duration.ofMillis(250)).untilAsserted(() ->
                assertSeatsStatus(showtime.showtimeId(), selectedSeats, "AVAILABLE")
        );

        AuthSession nextCustomer = registerAndLoginCustomer("e2e-rebook");
        HttpResult rebookRes = postJson(
                gatewayUrl("/api/v1/bookings"),
                Map.of("showtimeId", showtime.showtimeId(), "seatIds", selectedSeats),
                nextCustomer.token(),
                Map.of()
        );
        assertThat(rebookRes.status()).isEqualTo(201);
    }

    @Test
    void shouldConfirmBookingWhenRetryingSuccessPaymentAfterFailedPayment() {
        String adminToken = loginAsAdmin();
        ShowtimeSetup showtime = createShowtimeWithSeats(adminToken, new BigDecimal("95000.00"));
        List<Long> selectedSeats = List.of(showtime.seatIds().get(0));

        AuthSession customer = registerAndLoginCustomer("e2e-retry");

        HttpResult bookingRes = postJson(
                gatewayUrl("/api/v1/bookings"),
                Map.of("showtimeId", showtime.showtimeId(), "seatIds", selectedSeats),
                customer.token(),
                Map.of()
        );
        assertThat(bookingRes.status()).isEqualTo(201);
        UUID bookingId = UUID.fromString(bookingRes.json().get("bookingId").asText());

        HttpResult failedPaymentRes = postJson(
                gatewayUrl("/api/v1/payments"),
                Map.of(
                        "bookingId", bookingId.toString(),
                        "amount", new BigDecimal("95000.00"),
                        "simulateOutcome", "FAILED",
                        "failureReason", "Card declined"
                ),
                customer.token(),
                Map.of("Idempotency-Key", UUID.randomUUID().toString())
        );
        assertThat(failedPaymentRes.status()).isEqualTo(201);
        assertThat(failedPaymentRes.json().get("status").asText()).isEqualTo("FAILED");

        HttpResult retrySuccessRes = postJson(
                gatewayUrl("/api/v1/payments"),
                Map.of(
                        "bookingId", bookingId.toString(),
                        "amount", new BigDecimal("95000.00"),
                        "simulateOutcome", "SUCCESS"
                ),
                customer.token(),
                Map.of("Idempotency-Key", UUID.randomUUID().toString())
        );
        assertThat(retrySuccessRes.status()).isEqualTo(201);
        assertThat(retrySuccessRes.json().get("status").asText()).isEqualTo("SUCCESS");

        await().atMost(Duration.ofSeconds(15)).pollInterval(Duration.ofMillis(250)).untilAsserted(() -> {
            HttpResult bookingCheck = getJson(gatewayUrl("/api/v1/bookings/" + bookingId), customer.token());
            assertThat(bookingCheck.status()).isEqualTo(200);
            assertThat(bookingCheck.json().get("status").asText()).isEqualTo("CONFIRMED");
            assertSeatsStatus(showtime.showtimeId(), selectedSeats, "BOOKED");
        });
    }

    @Test
    void shouldRefundLatePaymentWhenBookingAlreadyExpired() {
        String adminToken = loginAsAdmin();
        ShowtimeSetup showtime = createShowtimeWithSeats(adminToken, new BigDecimal("110000.00"));
        List<Long> selectedSeats = List.of(showtime.seatIds().get(0));

        AuthSession customer = registerAndLoginCustomer("e2e-latepay");

        HttpResult bookingRes = postJson(
                gatewayUrl("/api/v1/bookings"),
                Map.of("showtimeId", showtime.showtimeId(), "seatIds", selectedSeats),
                customer.token(),
                Map.of()
        );
        assertThat(bookingRes.status()).isEqualTo(201);
        UUID bookingId = UUID.fromString(bookingRes.json().get("bookingId").asText());

        // Fast-forward booking expiry in booking_db and trigger expiry job
        JdbcTemplate bookingJdbc = BOOKING_CTX.getBean(JdbcTemplate.class);
        int updated = bookingJdbc.update(
                "UPDATE bookings SET expires_at = NOW() - INTERVAL '1 minute' WHERE id = ?",
                bookingId
        );
        assertThat(updated).isEqualTo(1);
        BOOKING_CTX.getBean(BookingExpiryService.class).expireOverdueBookings();

        await().atMost(Duration.ofSeconds(15)).pollInterval(Duration.ofMillis(250)).untilAsserted(() -> {
            HttpResult bookingCheck = getJson(gatewayUrl("/api/v1/bookings/" + bookingId), customer.token());
            assertThat(bookingCheck.status()).isEqualTo(200);
            assertThat(bookingCheck.json().get("status").asText()).isEqualTo("EXPIRED");
            assertSeatsStatus(showtime.showtimeId(), selectedSeats, "AVAILABLE");
        });

        HttpResult latePaymentRes = postJson(
                gatewayUrl("/api/v1/payments"),
                Map.of(
                        "bookingId", bookingId.toString(),
                        "amount", new BigDecimal("110000.00"),
                        "simulateOutcome", "SUCCESS"
                ),
                customer.token(),
                Map.of("Idempotency-Key", UUID.randomUUID().toString())
        );
        assertThat(latePaymentRes.status()).isEqualTo(201);
        String paymentId = latePaymentRes.json().get("paymentId").asText();

        await().atMost(Duration.ofSeconds(15)).pollInterval(Duration.ofMillis(250)).untilAsserted(() -> {
            HttpResult paymentCheck = getJson(gatewayUrl("/api/v1/payments/" + paymentId), customer.token());
            assertThat(paymentCheck.status()).isEqualTo(200);
            assertThat(paymentCheck.json().get("status").asText()).isEqualTo("REFUNDED");

            HttpResult bookingCheck = getJson(gatewayUrl("/api/v1/bookings/" + bookingId), customer.token());
            assertThat(bookingCheck.status()).isEqualTo(200);
            assertThat(bookingCheck.json().get("status").asText()).isEqualTo("EXPIRED");
            assertSeatsStatus(showtime.showtimeId(), selectedSeats, "AVAILABLE");
        });
    }
}
