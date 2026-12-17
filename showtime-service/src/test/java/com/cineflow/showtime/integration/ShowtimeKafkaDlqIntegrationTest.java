package com.cineflow.showtime.integration;

import com.cineflow.common.event.BookingConfirmedEvent;
import com.cineflow.common.event.BookingExpiredEvent;
import com.cineflow.common.event.NonRetryableEventException;
import com.cineflow.common.event.SagaTopics;
import com.cineflow.showtime.dto.HoldSeatsRequest;
import com.cineflow.showtime.dto.HoldSeatsResponse;
import com.cineflow.showtime.dto.MovieRequest;
import com.cineflow.showtime.dto.MovieResponse;
import com.cineflow.showtime.dto.ScreenRoomRequest;
import com.cineflow.showtime.dto.ScreenRoomResponse;
import com.cineflow.showtime.dto.ShowtimeRequest;
import com.cineflow.showtime.dto.ShowtimeResponse;
import com.cineflow.showtime.dto.ShowtimeSeatResponse;
import com.cineflow.showtime.dto.TheaterRequest;
import com.cineflow.showtime.dto.TheaterResponse;
import com.cineflow.showtime.entity.SeatStatus;
import com.cineflow.showtime.repository.ShowtimeSeatRepository;
import com.cineflow.showtime.service.ShowtimeSeatSagaService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@TestPropertySource(properties = {
        "spring.kafka.consumer.group-id=showtime-service-dlq-test",
        "showtime.kafka.retry.max-retries=3",
        "showtime.kafka.retry.initial-interval=50ms",
        "showtime.kafka.retry.multiplier=2.0",
        "showtime.kafka.retry.max-interval=200ms"
})
class ShowtimeKafkaDlqIntegrationTest extends AbstractIntegrationTest {

    private static final String GROUP_ID = "showtime-service-dlq-test";

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private ShowtimeSeatRepository showtimeSeatRepository;

    @Autowired
    private KafkaTemplate<String, String> kafkaTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoSpyBean
    private ShowtimeSeatSagaService showtimeSeatSagaService;

    @BeforeEach
    void resetSpy() {
        Mockito.reset(showtimeSeatSagaService);
    }

    @Test
    void shouldRecoverFromTransientFailureOnRetryWithoutPublishingToDlt() throws Exception {
        ShowtimeResponse showtime = createSampleShowtime("Retry Movie", 120, "DLQ Room 1");
        ShowtimeSeatResponse seat = fetchSeats(showtime.id()).get(0);
        UUID bookingId = UUID.randomUUID();
        holdSeats(showtime.id(), bookingId, 101L, List.of(seat.seatId()));

        BookingConfirmedEvent event = new BookingConfirmedEvent(
                UUID.randomUUID(),
                bookingId,
                showtime.id(),
                101L,
                List.of(seat.id()),
                List.of(seat.seatCode()),
                new BigDecimal("95000.00"),
                Instant.now()
        );

        AtomicInteger attempts = new AtomicInteger(0);
        doAnswer(invocation -> {
            if (attempts.incrementAndGet() <= 2) {
                throw new RuntimeException("Transient DB hiccup");
            }
            return invocation.callRealMethod();
        }).when(showtimeSeatSagaService).confirmSeats(any(BookingConfirmedEvent.class));

        send(SagaTopics.BOOKING_CONFIRMED, bookingId.toString(), objectMapper.writeValueAsString(event));

        awaitUntil(() -> attempts.get() == 3 && isSeatStatus(seat.id(), SeatStatus.BOOKED), 10_000L);
        assertThat(attempts.get()).isEqualTo(3);

        String dltTopic = SagaTopics.dltTopic(SagaTopics.BOOKING_CONFIRMED, GROUP_ID);
        assertThat(pollForKey(dltTopic, bookingId.toString(), 1_000L)).isNull();
    }

    @Test
    void shouldRouteExhaustedRetriesToPerServiceDltWithDiagnosticHeaders() throws Exception {
        UUID bookingId = UUID.randomUUID();
        BookingExpiredEvent event = new BookingExpiredEvent(
                UUID.randomUUID(),
                bookingId,
                999L,
                102L,
                List.of(1L),
                Instant.now()
        );
        String payload = objectMapper.writeValueAsString(event);

        doThrow(new RuntimeException("Persistent DB outage"))
                .when(showtimeSeatSagaService)
                .releaseSeats(eq(999L), eq(bookingId), any(), eq("EXPIRED"));

        send(SagaTopics.BOOKING_EXPIRED, bookingId.toString(), payload);

        String dltTopic = SagaTopics.dltTopic(SagaTopics.BOOKING_EXPIRED, GROUP_ID);
        ConsumerRecord<String, String> dltRecord = pollForKey(dltTopic, bookingId.toString(), 10_000L);

        assertThat(dltRecord).isNotNull();
        assertThat(dltRecord.value()).isEqualTo(payload);
        assertThat(headerAsString(dltRecord, KafkaHeaders.DLT_ORIGINAL_TOPIC)).isEqualTo(SagaTopics.BOOKING_EXPIRED);
        assertThat(dltRecord.headers().lastHeader(KafkaHeaders.DLT_ORIGINAL_PARTITION)).isNotNull();
        assertThat(dltRecord.headers().lastHeader(KafkaHeaders.DLT_ORIGINAL_OFFSET)).isNotNull();
        assertThat(headerAsString(dltRecord, KafkaHeaders.DLT_ORIGINAL_CONSUMER_GROUP)).isEqualTo(GROUP_ID);
        assertThat(headerAsString(dltRecord, KafkaHeaders.DLT_EXCEPTION_MESSAGE)).contains("Persistent DB outage");
        assertThat(headerAsString(dltRecord, KafkaHeaders.DLT_EXCEPTION_FQCN)).isNotBlank();
        assertThat(headerAsString(dltRecord, KafkaHeaders.DLT_EXCEPTION_STACKTRACE)).isNotBlank();

        verify(showtimeSeatSagaService, times(4))
                .releaseSeats(eq(999L), eq(bookingId), any(), eq("EXPIRED"));
    }

    @Test
    void shouldRouteMalformedAndIncompletePoisonPillsStraightToDltWithoutRetries() throws Exception {
        ShowtimeResponse showtime = createSampleShowtime("Poison Pill Movie", 130, "DLQ Room 2");
        ShowtimeSeatResponse sentinelSeat = fetchSeats(showtime.id()).get(0);

        String malformedKey = "malformed-" + UUID.randomUUID();
        String incompleteKey = "incomplete-" + UUID.randomUUID();

        send(SagaTopics.BOOKING_CONFIRMED, malformedKey, "{not-valid-json");
        send(SagaTopics.BOOKING_CONFIRMED, incompleteKey, "{}");

        // Sentinel valid event must still be processed after poison pills
        UUID sentinelBookingId = UUID.randomUUID();
        holdSeats(showtime.id(), sentinelBookingId, 103L, List.of(sentinelSeat.seatId()));
        BookingConfirmedEvent sentinelEvent = new BookingConfirmedEvent(
                UUID.randomUUID(),
                sentinelBookingId,
                showtime.id(),
                103L,
                List.of(sentinelSeat.id()),
                List.of(sentinelSeat.seatCode()),
                new BigDecimal("95000.00"),
                Instant.now()
        );
        send(SagaTopics.BOOKING_CONFIRMED, sentinelBookingId.toString(), objectMapper.writeValueAsString(sentinelEvent));

        awaitUntil(() -> isSeatStatus(sentinelSeat.id(), SeatStatus.BOOKED), 10_000L);

        String dltTopic = SagaTopics.dltTopic(SagaTopics.BOOKING_CONFIRMED, GROUP_ID);
        ConsumerRecord<String, String> malformedDlt = pollForKey(dltTopic, malformedKey, 10_000L);
        ConsumerRecord<String, String> incompleteDlt = pollForKey(dltTopic, incompleteKey, 10_000L);

        assertPoisonPillDltRecord(malformedDlt, "{not-valid-json", SagaTopics.BOOKING_CONFIRMED);
        assertPoisonPillDltRecord(incompleteDlt, "{}", SagaTopics.BOOKING_CONFIRMED);

        // confirmSeats was invoked exactly once for "{}" (0 retries) and once for sentinel (never for malformed JSON)
        verify(showtimeSeatSagaService, timeout(10_000).times(2)).confirmSeats(any(BookingConfirmedEvent.class));
    }

    private void assertPoisonPillDltRecord(ConsumerRecord<String, String> dltRecord, String expectedPayload, String originalTopic) {
        assertThat(dltRecord).isNotNull();
        assertThat(dltRecord.value()).isEqualTo(expectedPayload);
        assertThat(headerAsString(dltRecord, KafkaHeaders.DLT_ORIGINAL_TOPIC)).isEqualTo(originalTopic);
        assertThat(headerAsString(dltRecord, KafkaHeaders.DLT_ORIGINAL_CONSUMER_GROUP)).isEqualTo(GROUP_ID);
        assertThat(headerAsString(dltRecord, KafkaHeaders.DLT_EXCEPTION_CAUSE_FQCN))
                .isEqualTo(NonRetryableEventException.class.getName());
        assertThat(headerAsString(dltRecord, KafkaHeaders.DLT_EXCEPTION_STACKTRACE)).isNotBlank();
    }

    private ConsumerRecord<String, String> pollForKey(String topic, String expectedKey, long timeoutMs) {
        Properties props = new Properties();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "dlt-verifier-" + UUID.randomUUID());
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());

        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(props)) {
            consumer.subscribe(List.of(topic));
            long deadline = System.currentTimeMillis() + timeoutMs;
            while (System.currentTimeMillis() < deadline) {
                ConsumerRecords<String, String> records = consumer.poll(Duration.ofMillis(200));
                for (ConsumerRecord<String, String> record : records) {
                    if (expectedKey.equals(record.key())) {
                        return record;
                    }
                }
            }
        }
        return null;
    }

    private String headerAsString(ConsumerRecord<String, String> record, String headerName) {
        Header header = record.headers().lastHeader(headerName);
        return header != null ? new String(header.value(), StandardCharsets.UTF_8) : null;
    }

    private void holdSeats(Long showtimeId, UUID bookingId, Long userId, List<Long> seatIds) {
        ResponseEntity<HoldSeatsResponse> resp = restTemplate.postForEntity(
                "/internal/showtimes/{id}/seats/hold",
                new HoldSeatsRequest(bookingId, userId, seatIds, OffsetDateTime.now(ZoneOffset.ofHours(7)).plusMinutes(10)),
                HoldSeatsResponse.class,
                showtimeId
        );
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    private ShowtimeResponse createSampleShowtime(String title, int duration, String roomName) {
        MovieResponse movie = restTemplate.postForObject(
                "/api/v1/movies",
                new MovieRequest(title, duration, "Sci-Fi", LocalDate.of(2026, 12, 1)),
                MovieResponse.class
        );
        TheaterResponse theater = restTemplate.postForObject(
                "/api/v1/theaters",
                new TheaterRequest("CineFlow " + roomName, "HCMC"),
                TheaterResponse.class
        );
        ScreenRoomResponse room = restTemplate.postForObject(
                "/api/v1/theaters/{theaterId}/rooms",
                new ScreenRoomRequest(roomName),
                ScreenRoomResponse.class,
                theater.id()
        );
        return restTemplate.postForObject(
                "/api/v1/showtimes",
                new ShowtimeRequest(movie.id(), room.id(), OffsetDateTime.of(2026, 12, 20, 19, 0, 0, 0, ZoneOffset.ofHours(7)), new BigDecimal("95000.00")),
                ShowtimeResponse.class
        );
    }

    private List<ShowtimeSeatResponse> fetchSeats(Long showtimeId) {
        ResponseEntity<List<ShowtimeSeatResponse>> response = restTemplate.exchange(
                "/api/v1/showtimes/{id}/seats",
                HttpMethod.GET,
                null,
                new ParameterizedTypeReference<>() {},
                showtimeId
        );
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return response.getBody();
    }

    private boolean isSeatStatus(Long showtimeSeatId, SeatStatus expected) {
        return showtimeSeatRepository.findById(showtimeSeatId)
                .map(seat -> seat.getStatus() == expected)
                .orElse(false);
    }

    private void send(String topic, String key, String payload) throws Exception {
        kafkaTemplate.send(topic, key, payload).get(5, TimeUnit.SECONDS);
    }

    private void awaitUntil(BooleanSupplier condition, long timeoutMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(100);
        }
        assertThat(condition.getAsBoolean()).as("Condition not met within %d ms", timeoutMs).isTrue();
    }
}
