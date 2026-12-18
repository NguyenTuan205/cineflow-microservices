package com.cineflow.booking.integration;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.kafka.KafkaContainer;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "management.zipkin.tracing.export.enabled=false"
)
@AutoConfigureObservability
public abstract class AbstractIntegrationTest {

    @ServiceConnection
    protected static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    protected static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine")
            .withExposedPorts(6379);

    @ServiceConnection
    protected static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka-native:3.8.0");

    protected static final HttpServer SHOWTIME_STUB_SERVER;
    protected static final AtomicReference<Function<StubRequest, StubResponse>> SHOWTIME_STUB_HANDLER =
            new AtomicReference<>();
    protected static final AtomicInteger SHOWTIME_REQUEST_COUNT = new AtomicInteger();

    static {
        POSTGRES.start();
        REDIS.start();
        KAFKA.start();
        SHOWTIME_STUB_SERVER = startShowtimeStubServer();
    }

    @DynamicPropertySource
    static void registerDynamicProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        registry.add("clients.showtime.url", () -> "http://localhost:" + SHOWTIME_STUB_SERVER.getAddress().getPort());
        registry.add("booking.expiry.enabled", () -> "false");
        registry.add("booking.outbox.relay.enabled", () -> "false");
    }

    private static HttpServer startShowtimeStubServer() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress(0), 0);
            server.setExecutor(Executors.newCachedThreadPool());
            server.createContext("/internal/showtimes/", AbstractIntegrationTest::handleStubExchange);
            server.start();
            return server;
        } catch (IOException ex) {
            throw new UncheckedIOException("Failed to start stub Showtime HTTP server", ex);
        }
    }

    private static void handleStubExchange(HttpExchange exchange) throws IOException {
        SHOWTIME_REQUEST_COUNT.incrementAndGet();
        String path = exchange.getRequestURI().getPath();
        String requestBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);

        Function<StubRequest, StubResponse> handler = SHOWTIME_STUB_HANDLER.get();
        StubResponse response = handler != null
                ? handler.apply(new StubRequest(path, requestBody))
                : new StubResponse(500, "{\"status\":500,\"error\":\"Internal Server Error\",\"message\":\"No stub configured\"}");

        byte[] responseBytes = response.body().getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(response.status(), responseBytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(responseBytes);
        }
    }

    protected record StubRequest(String path, String body) {
    }

    protected record StubResponse(int status, String body) {
    }
}
