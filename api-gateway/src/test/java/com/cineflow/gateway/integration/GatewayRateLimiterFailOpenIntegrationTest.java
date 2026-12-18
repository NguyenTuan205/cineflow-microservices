package com.cineflow.gateway.integration;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.reactive.AutoConfigureWebTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

import javax.crypto.SecretKey;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureWebTestClient
class GatewayRateLimiterFailOpenIntegrationTest {

    private static HttpServer downstreamServer;
    private static int unavailableRedisPort;

    @Autowired
    private WebTestClient webTestClient;

    @Value("${jwt.secret}")
    private String jwtSecret;

    @BeforeAll
    static void startDownstreamAndAllocateClosedPort() throws IOException {
        downstreamServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        downstreamServer.createContext("/", GatewayRateLimiterFailOpenIntegrationTest::handleRequest);
        downstreamServer.start();

        try (ServerSocket socket = new ServerSocket(0)) {
            unavailableRedisPort = socket.getLocalPort();
        }
    }

    @AfterAll
    static void stopDownstreamServer() {
        if (downstreamServer != null) {
            downstreamServer.stop(0);
        }
    }

    @DynamicPropertySource
    static void registerProperties(DynamicPropertyRegistry registry) {
        String baseUrl = "http://127.0.0.1:" + downstreamServer.getAddress().getPort();
        registry.add("AUTH_SERVICE_URL", () -> baseUrl);
        registry.add("SHOWTIME_SERVICE_URL", () -> baseUrl);
        registry.add("BOOKING_SERVICE_URL", () -> baseUrl);
        registry.add("PAYMENT_SERVICE_URL", () -> baseUrl);

        registry.add("spring.data.redis.host", () -> "127.0.0.1");
        registry.add("spring.data.redis.port", () -> unavailableRedisPort);
        registry.add("RATE_LIMIT_REDIS_TIMEOUT", () -> "200ms");
    }

    @Test
    void shouldFailOpenLogWarningAndForwardRequestWhenRedisIsUnavailable(CapturedOutput output) {
        String token = signToken("777", "CUSTOMER", Instant.now().plusSeconds(3600));

        webTestClient.post()
                .uri("/api/v1/bookings")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .exchange()
                .expectStatus().isOk()
                .expectHeader().doesNotExist("X-RateLimit-Remaining");

        assertThat(output.getOut())
                .contains("WARN")
                .contains("Redis rate limiter unavailable for route=booking-service key=user:777; failing open");
    }

    private String signToken(String subject, String role, Instant expiresAt) {
        SecretKey key = Keys.hmacShaKeyFor(jwtSecret.getBytes(StandardCharsets.UTF_8));
        return Jwts.builder()
                .subject(subject)
                .claim("email", "user-" + subject + "@example.com")
                .claim("role", role)
                .issuedAt(Date.from(Instant.now().minusSeconds(60)))
                .expiration(Date.from(expiresAt))
                .signWith(key, Jwts.SIG.HS256)
                .compact();
    }

    private static void handleRequest(HttpExchange exchange) throws IOException {
        byte[] body = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, body.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(body);
        }
    }
}
