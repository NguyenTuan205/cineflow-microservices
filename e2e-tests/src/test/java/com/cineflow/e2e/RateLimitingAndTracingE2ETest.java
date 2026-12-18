package com.cineflow.e2e;

import com.cineflow.common.event.SagaTopics;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class RateLimitingAndTracingE2ETest extends AbstractE2ETest {

    @Test
    void shouldReturn429ApiErrorWithRateLimitHeadersWhenExceedingBookingBurstAtGateway() {
        AuthSession customer = registerAndLoginCustomer("e2e-ratelimit");

        HttpResult throttled = null;
        int okCount = 0;
        for (int i = 0; i < 20; i++) {
            HttpResult res = getJson(gatewayUrl("/api/v1/bookings"), customer.token());
            if (res.status() == 200) {
                okCount++;
                assertThat(res.headers().getFirst("X-RateLimit-Remaining")).isNotNull();
            } else if (res.status() == 429) {
                throttled = res;
                break;
            }
        }

        assertThat(okCount).isGreaterThanOrEqualTo(1);
        assertThat(throttled).isNotNull();
        assertThat(throttled.status()).isEqualTo(429);
        assertThat(throttled.headers().getFirst("X-RateLimit-Remaining")).isEqualTo("0");
        assertThat(throttled.headers().getFirst("X-RateLimit-Burst-Capacity")).isEqualTo("10");
        assertThat(throttled.json().get("status").asInt()).isEqualTo(429);
        assertThat(throttled.json().get("error").asText()).isEqualTo("Too Many Requests");
        assertThat(throttled.json().get("path").asText()).isEqualTo("/api/v1/bookings");
        assertThat(throttled.json().get("message").asText()).isNotBlank();
        assertThat(throttled.json().get("timestamp").asText()).isNotBlank();
    }

    @Test
    void shouldPropagateSingleTraceIdAcrossGatewayPaymentOutboxKafkaAndBookingOutbox() throws Exception {
        String adminToken = loginAsAdmin();
        ShowtimeSetup showtime = createShowtimeWithSeats(adminToken, new BigDecimal("110000.00"));
        AuthSession customer = registerAndLoginCustomer("e2e-trace-saga");
        long targetSeatId = showtime.seatIds().get(0);

        HttpResult bookingRes = postJson(
                gatewayUrl("/api/v1/bookings"),
                Map.of("showtimeId", showtime.showtimeId(), "seatIds", List.of(targetSeatId)),
                customer.token(),
                Map.of()
        );
        assertThat(bookingRes.status()).isEqualTo(201);
        String bookingId = bookingRes.json().get("bookingId").asText();

        String expectedTraceId = "7cf92f3577b34da6a3ce929d0e0e4736";
        String incomingTraceparent = "00-" + expectedTraceId + "-00f067aa0ba902b7-01";

        HttpResult paymentRes = postJson(
                gatewayUrl("/api/v1/payments"),
                Map.of(
                        "bookingId", bookingId,
                        "amount", new BigDecimal("110000.00"),
                        "simulateOutcome", "SUCCESS"
                ),
                customer.token(),
                Map.of(
                        "Idempotency-Key", "e2e-trace-pay-" + UUID.randomUUID(),
                        "traceparent", incomingTraceparent
                )
        );
        assertThat(paymentRes.status()).isEqualTo(201);

        ConsumerRecord<String, String> confirmedRecord = consumeRecordForKey(
                SagaTopics.BOOKING_CONFIRMED,
                bookingId
        );
        Header traceparentHeader = confirmedRecord.headers().lastHeader("traceparent");
        assertThat(traceparentHeader).isNotNull();
        String confirmedTraceparent = new String(traceparentHeader.value(), StandardCharsets.UTF_8);
        assertThat(confirmedTraceparent)
                .startsWith("00-" + expectedTraceId + "-")
                .isNotEqualTo(incomingTraceparent);

        awaitBookingConfirmedAndSeatBooked(customer.token(), bookingId, showtime.showtimeId(), targetSeatId);
    }

    private void awaitBookingConfirmedAndSeatBooked(String token, String bookingId, long showtimeId, long seatId)
            throws InterruptedException {
        long deadline = System.currentTimeMillis() + 15_000L;
        while (System.currentTimeMillis() < deadline) {
            HttpResult booking = getJson(gatewayUrl("/api/v1/bookings/" + bookingId), token);
            HttpResult seats = getJson(gatewayUrl("/api/v1/showtimes/" + showtimeId + "/seats"), null);
            if (booking.status() == 200
                    && "CONFIRMED".equals(booking.json().get("status").asText())
                    && seats.status() == 200
                    && "BOOKED".equals(seatStatus(seats.json(), seatId))) {
                return;
            }
            Thread.sleep(200);
        }
        throw new AssertionError("Timed out waiting for booking " + bookingId + " to reach CONFIRMED and seat BOOKED");
    }

    private ConsumerRecord<String, String> consumeRecordForKey(String topic, String expectedKey) {
        Properties props = new Properties();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "e2e-trace-verifier-" + UUID.randomUUID());
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());

        try (Consumer<String, String> consumer = new KafkaConsumer<>(props)) {
            consumer.subscribe(List.of(topic));
            long deadline = System.currentTimeMillis() + 15_000L;
            while (System.currentTimeMillis() < deadline) {
                ConsumerRecords<String, String> polled = consumer.poll(Duration.ofMillis(250));
                for (ConsumerRecord<String, String> record : polled) {
                    if (expectedKey.equals(record.key())) {
                        return record;
                    }
                }
            }
        }
        throw new AssertionError("Did not receive Kafka record on topic " + topic + " with key " + expectedKey);
    }
}
