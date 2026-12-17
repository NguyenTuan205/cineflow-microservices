package com.cineflow.e2e;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

class HappyPathSagaE2ETest extends AbstractE2ETest {

    @Test
    void shouldCompleteFullBookingPaymentAndNotificationSagaThroughGateway() {
        String adminToken = loginAsAdmin();
        ShowtimeSetup showtime = createShowtimeWithSeats(adminToken, new BigDecimal("120000.00"));
        assertThat(showtime.seatIds()).hasSize(50);

        List<Long> selectedSeatIds = showtime.seatIds().subList(0, 2);
        assertSeatsStatus(showtime.showtimeId(), selectedSeatIds, "AVAILABLE");

        AuthSession customer = registerAndLoginCustomer("e2e-customer");

        HttpResult bookingRes = postJson(
                gatewayUrl("/api/v1/bookings"),
                Map.of("showtimeId", showtime.showtimeId(), "seatIds", selectedSeatIds),
                customer.token(),
                Map.of()
        );
        assertThat(bookingRes.status()).isEqualTo(201);
        UUID bookingId = UUID.fromString(bookingRes.json().get("bookingId").asText());
        assertThat(bookingRes.json().get("status").asText()).isEqualTo("PENDING");
        assertThat(OffsetDateTime.parse(bookingRes.json().get("expiresAt").asText()))
                .isAfter(OffsetDateTime.now().plusMinutes(9));
        assertThat(new BigDecimal(bookingRes.json().get("totalAmount").asText()))
                .isEqualByComparingTo("240000.00");

        assertSeatsStatus(showtime.showtimeId(), selectedSeatIds, "LOCKED");

        String idempotencyKey = UUID.randomUUID().toString();
        Map<String, Object> paymentRequest = Map.of(
                "bookingId", bookingId.toString(),
                "amount", new BigDecimal("240000.00"),
                "simulateOutcome", "SUCCESS"
        );

        HttpResult paymentRes = postJson(
                gatewayUrl("/api/v1/payments"),
                paymentRequest,
                customer.token(),
                Map.of("Idempotency-Key", idempotencyKey)
        );
        assertThat(paymentRes.status()).isEqualTo(201);
        String paymentId = paymentRes.json().get("paymentId").asText();
        assertThat(paymentRes.json().get("status").asText()).isEqualTo("SUCCESS");

        HttpResult retryPaymentRes = postJson(
                gatewayUrl("/api/v1/payments"),
                paymentRequest,
                customer.token(),
                Map.of("Idempotency-Key", idempotencyKey)
        );
        assertThat(retryPaymentRes.status()).isEqualTo(200);
        assertThat(retryPaymentRes.json().get("paymentId").asText()).isEqualTo(paymentId);

        await().atMost(Duration.ofSeconds(15)).pollInterval(Duration.ofMillis(250)).untilAsserted(() -> {
            HttpResult bookingCheck = getJson(gatewayUrl("/api/v1/bookings/" + bookingId), customer.token());
            assertThat(bookingCheck.status()).isEqualTo(200);
            assertThat(bookingCheck.json().get("status").asText()).isEqualTo("CONFIRMED");

            assertSeatsStatus(showtime.showtimeId(), selectedSeatIds, "BOOKED");

            HttpResult notificationsRes = getJson(
                    notificationUrl("/api/v1/notifications?bookingId=" + bookingId + "&userId=" + customer.userId()),
                    null
            );
            assertThat(notificationsRes.status()).isEqualTo(200);
            assertThat(notificationsRes.json()).hasSize(1);
            assertThat(notificationsRes.json().get(0).get("type").asText()).isEqualTo("TICKET_ISSUED");
            assertThat(notificationsRes.json().get(0).get("ticketCode").asText()).isNotBlank();
        });
    }
}
