package com.cineflow.e2e;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

class HappyPathSagaE2ETest extends AbstractE2ETest {

    @Test
    void shouldCompleteFullBookingPaymentAndNotificationSagaThroughGateway() {
        String adminToken = loginAsAdmin();

        HttpResult movieRes = postJson(
                gatewayUrl("/api/v1/movies"),
                Map.of(
                        "title", "Interstellar E2E",
                        "durationMinutes", 169,
                        "genre", "Sci-Fi",
                        "releaseDate", "2026-01-15"
                ),
                adminToken,
                Map.of()
        );
        assertThat(movieRes.status()).isEqualTo(201);
        long movieId = movieRes.json().get("id").asLong();

        HttpResult theaterRes = postJson(
                gatewayUrl("/api/v1/theaters"),
                Map.of("name", "CineFlow IMAX E2E", "address", "123 Galaxy Ave"),
                adminToken,
                Map.of()
        );
        assertThat(theaterRes.status()).isEqualTo(201);
        long theaterId = theaterRes.json().get("id").asLong();

        HttpResult roomRes = postJson(
                gatewayUrl("/api/v1/theaters/" + theaterId + "/rooms"),
                Map.of("name", "IMAX Hall 1"),
                adminToken,
                Map.of()
        );
        assertThat(roomRes.status()).isEqualTo(201);
        long roomId = roomRes.json().get("id").asLong();

        BigDecimal basePrice = new BigDecimal("120000.00");
        HttpResult showtimeRes = postJson(
                gatewayUrl("/api/v1/showtimes"),
                Map.of(
                        "movieId", movieId,
                        "roomId", roomId,
                        "startTime", OffsetDateTime.now().plusDays(2).toString(),
                        "basePrice", basePrice
                ),
                adminToken,
                Map.of()
        );
        assertThat(showtimeRes.status()).isEqualTo(201);
        long showtimeId = showtimeRes.json().get("id").asLong();

        HttpResult seatsRes = getJson(gatewayUrl("/api/v1/showtimes/" + showtimeId + "/seats"), null);
        assertThat(seatsRes.status()).isEqualTo(200);
        assertThat(seatsRes.json()).hasSize(50);

        List<Long> selectedSeatIds = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            JsonNode seat = seatsRes.json().get(i);
            assertThat(seat.get("status").asText()).isEqualTo("AVAILABLE");
            selectedSeatIds.add(seat.get("seatId").asLong());
        }

        String customerEmail = "e2e-customer-" + UUID.randomUUID() + "@cineflow.local";
        AuthSession registered = registerCustomer(customerEmail, "Customer123!", "E2E Customer");
        String customerToken = login(customerEmail, "Customer123!");
        AuthSession customer = new AuthSession(registered.userId(), customerToken);

        HttpResult bookingRes = postJson(
                gatewayUrl("/api/v1/bookings"),
                Map.of("showtimeId", showtimeId, "seatIds", selectedSeatIds),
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

        HttpResult heldSeatsRes = getJson(gatewayUrl("/api/v1/showtimes/" + showtimeId + "/seats"), null);
        assertThat(heldSeatsRes.status()).isEqualTo(200);
        for (Long seatId : selectedSeatIds) {
            assertThat(seatStatus(heldSeatsRes.json(), seatId)).isEqualTo("LOCKED");
        }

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

            HttpResult seatsCheck = getJson(gatewayUrl("/api/v1/showtimes/" + showtimeId + "/seats"), null);
            assertThat(seatsCheck.status()).isEqualTo(200);
            for (Long seatId : selectedSeatIds) {
                assertThat(seatStatus(seatsCheck.json(), seatId)).isEqualTo("BOOKED");
            }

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

    private static String seatStatus(JsonNode seatsArray, long seatId) {
        for (JsonNode seat : seatsArray) {
            if (seat.get("seatId").asLong() == seatId) {
                return seat.get("status").asText();
            }
        }
        throw new AssertionError("Seat not found in response: " + seatId);
    }
}
