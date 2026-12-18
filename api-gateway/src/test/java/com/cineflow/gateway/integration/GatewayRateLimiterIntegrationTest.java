package com.cineflow.gateway.integration;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.reactive.AutoConfigureWebTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import javax.crypto.SecretKey;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;

@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureWebTestClient
class GatewayRateLimiterIntegrationTest {

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine")
            .withExposedPorts(6379);

    private static HttpServer downstreamServer;

    @Autowired
    private WebTestClient webTestClient;

    @Value("${jwt.secret}")
    private String jwtSecret;

    @BeforeAll
    static void startDownstreamServer() throws IOException {
        downstreamServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        downstreamServer.createContext("/", GatewayRateLimiterIntegrationTest::handleRequest);
        downstreamServer.start();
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

        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));

        registry.add("RATE_LIMIT_BOOKING_REPLENISH_RATE", () -> "1");
        registry.add("RATE_LIMIT_BOOKING_BURST_CAPACITY", () -> "2");
        registry.add("RATE_LIMIT_PAYMENT_REPLENISH_RATE", () -> "1");
        registry.add("RATE_LIMIT_PAYMENT_BURST_CAPACITY", () -> "2");
        registry.add("RATE_LIMIT_AUTH_REPLENISH_RATE", () -> "1");
        registry.add("RATE_LIMIT_AUTH_BURST_CAPACITY", () -> "2");
        registry.add("RATE_LIMIT_SHOWTIME_REPLENISH_RATE", () -> "1");
        registry.add("RATE_LIMIT_SHOWTIME_BURST_CAPACITY", () -> "2");
    }

    @Test
    void shouldReturn429ApiErrorWithRateLimitHeadersAndIsolateBucketsByAuthenticatedUser() {
        // Warm up Reactor/Lettuce connection using an unrelated user bucket so the burst assertions run within <1s.
        String warmupToken = signToken("999", "CUSTOMER", Instant.now().plusSeconds(3600));
        webTestClient.post()
                .uri("/api/v1/bookings")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + warmupToken)
                .exchange()
                .expectStatus().isOk();

        String userAToken = signToken("101", "CUSTOMER", Instant.now().plusSeconds(3600));
        String userBToken = signToken("102", "CUSTOMER", Instant.now().plusSeconds(3600));

        for (int i = 0; i < 2; i++) {
            webTestClient.post()
                    .uri("/api/v1/bookings")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + userAToken)
                    .exchange()
                    .expectStatus().isOk()
                    .expectHeader().exists("X-RateLimit-Remaining");
        }

        // Send up to 2 more requests so the assertion never flakes if an epoch-second boundary ticks mid-test.
        WebTestClient.ResponseSpec throttledBooking = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            WebTestClient.ResponseSpec res = webTestClient.post()
                    .uri("/api/v1/bookings")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + userAToken)
                    .exchange();
            if (res.returnResult(String.class).getStatus().equals(HttpStatus.TOO_MANY_REQUESTS)) {
                throttledBooking = webTestClient.post()
                        .uri("/api/v1/bookings")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userAToken)
                        .exchange();
                break;
            }
        }
        org.assertj.core.api.Assertions.assertThat(throttledBooking).isNotNull();
        throttledBooking
                .expectStatus().isEqualTo(HttpStatus.TOO_MANY_REQUESTS)
                .expectHeader().valueEquals("X-RateLimit-Remaining", "0")
                .expectHeader().valueEquals("X-RateLimit-Burst-Capacity", "2")
                .expectBody()
                .jsonPath("$.status").isEqualTo(429)
                .jsonPath("$.error").isEqualTo("Too Many Requests")
                .jsonPath("$.path").isEqualTo("/api/v1/bookings")
                .jsonPath("$.message").isNotEmpty()
                .jsonPath("$.timestamp").isNotEmpty();

        webTestClient.post()
                .uri("/api/v1/bookings")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + userBToken)
                .exchange()
                .expectStatus().isOk()
                .expectHeader().exists("X-RateLimit-Remaining");
    }

    @Test
    void shouldRateLimitAnonymousAuthRequestsByRemoteIpAndIgnoreSpoofedXForwardedFor() {
        String warmupToken = signToken("998", "CUSTOMER", Instant.now().plusSeconds(3600));
        webTestClient.post()
                .uri("/api/v1/payments")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + warmupToken)
                .exchange()
                .expectStatus().isOk();

        for (int i = 1; i <= 2; i++) {
            webTestClient.post()
                    .uri("/api/v1/auth/login")
                    .header("X-Forwarded-For", "10.0.0." + i)
                    .exchange()
                    .expectStatus().isOk()
                    .expectHeader().exists("X-RateLimit-Remaining");
        }

        // Send up to 2 more requests with different spoofed X-Forwarded-For headers to account for epoch-second ticks.
        boolean hit429 = false;
        for (int i = 3; i <= 4; i++) {
            WebTestClient.ResponseSpec res = webTestClient.post()
                    .uri("/api/v1/auth/login")
                    .header("X-Forwarded-For", "10.0.0." + i)
                    .exchange();
            if (res.returnResult(String.class).getStatus().equals(HttpStatus.TOO_MANY_REQUESTS)) {
                hit429 = true;
                break;
            }
        }
        org.assertj.core.api.Assertions.assertThat(hit429).isTrue();

        webTestClient.post()
                .uri("/api/v1/auth/login")
                .header("X-Forwarded-For", "10.0.0.5")
                .exchange()
                .expectStatus().isEqualTo(HttpStatus.TOO_MANY_REQUESTS)
                .expectHeader().valueEquals("X-RateLimit-Remaining", "0")
                .expectHeader().valueEquals("X-RateLimit-Burst-Capacity", "2")
                .expectBody()
                .jsonPath("$.status").isEqualTo(429)
                .jsonPath("$.error").isEqualTo("Too Many Requests")
                .jsonPath("$.path").isEqualTo("/api/v1/auth/login")
                .jsonPath("$.message").isNotEmpty()
                .jsonPath("$.timestamp").isNotEmpty();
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
