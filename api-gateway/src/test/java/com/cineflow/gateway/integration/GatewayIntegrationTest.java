package com.cineflow.gateway.integration;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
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

import javax.crypto.SecretKey;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureWebTestClient
class GatewayIntegrationTest {

    private static HttpServer downstreamServer;
    private static final AtomicReference<RecordedRequest> LAST_REQUEST = new AtomicReference<>();

    @Autowired
    private WebTestClient webTestClient;

    @Value("${jwt.secret}")
    private String jwtSecret;

    @BeforeAll
    static void startDownstreamServer() throws IOException {
        downstreamServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        downstreamServer.createContext("/", GatewayIntegrationTest::handleRequest);
        downstreamServer.start();
    }

    @AfterAll
    static void stopDownstreamServer() {
        if (downstreamServer != null) {
            downstreamServer.stop(0);
        }
    }

    @BeforeEach
    void resetRecordedRequest() {
        LAST_REQUEST.set(null);
    }

    @DynamicPropertySource
    static void registerDownstreamUrls(DynamicPropertyRegistry registry) {
        String baseUrl = "http://127.0.0.1:" + downstreamServer.getAddress().getPort();
        registry.add("AUTH_SERVICE_URL", () -> baseUrl);
        registry.add("SHOWTIME_SERVICE_URL", () -> baseUrl);
        registry.add("BOOKING_SERVICE_URL", () -> baseUrl);
        registry.add("PAYMENT_SERVICE_URL", () -> baseUrl);
    }

    @Test
    void shouldForwardPublicRequestsAndStripSpoofedIdentityHeaders() {
        webTestClient.post()
                .uri("/api/v1/auth/login")
                .header("X-User-Id", "999")
                .header("X-User-Role", "ADMIN")
                .exchange()
                .expectStatus().isOk();

        RecordedRequest authReq = LAST_REQUEST.get();
        assertThat(authReq).isNotNull();
        assertThat(authReq.path()).isEqualTo("/api/v1/auth/login");
        assertThat(authReq.headers()).doesNotContainKey("X-User-Id");
        assertThat(authReq.headers()).doesNotContainKey("X-User-Role");

        webTestClient.get()
                .uri("/api/v1/movies")
                .header("X-User-Id", "888")
                .exchange()
                .expectStatus().isOk();

        RecordedRequest showtimeReq = LAST_REQUEST.get();
        assertThat(showtimeReq).isNotNull();
        assertThat(showtimeReq.path()).isEqualTo("/api/v1/movies");
        assertThat(showtimeReq.headers()).doesNotContainKey("X-User-Id");
    }

    @Test
    void shouldVerifyJwtAndInjectIdentityHeadersOnProtectedRoutes() {
        String token = signToken("42", "CUSTOMER", jwtSecret, Instant.now().plusSeconds(3600));

        webTestClient.get()
                .uri("/api/v1/auth/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .header("X-User-Id", "999")
                .header("X-User-Role", "ADMIN")
                .exchange()
                .expectStatus().isOk();

        RecordedRequest meReq = LAST_REQUEST.get();
        assertThat(meReq.path()).isEqualTo("/api/v1/auth/me");
        assertThat(meReq.headers().get("X-User-Id")).isEqualTo("42");
        assertThat(meReq.headers().get("X-User-Role")).isEqualTo("CUSTOMER");

        webTestClient.post()
                .uri("/api/v1/bookings")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .exchange()
                .expectStatus().isOk();

        RecordedRequest bookingReq = LAST_REQUEST.get();
        assertThat(bookingReq.path()).isEqualTo("/api/v1/bookings");
        assertThat(bookingReq.headers().get("X-User-Id")).isEqualTo("42");
        assertThat(bookingReq.headers().get("X-User-Role")).isEqualTo("CUSTOMER");

        webTestClient.post()
                .uri("/api/v1/payments")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .exchange()
                .expectStatus().isOk();

        RecordedRequest paymentReq = LAST_REQUEST.get();
        assertThat(paymentReq.path()).isEqualTo("/api/v1/payments");
        assertThat(paymentReq.headers().get("X-User-Id")).isEqualTo("42");
        assertThat(paymentReq.headers().get("X-User-Role")).isEqualTo("CUSTOMER");
    }

    @Test
    void shouldRejectMissingMalformedInvalidOrExpiredJwtWithUnauthorizedApiError() {
        assertUnauthorizedApiError("/api/v1/bookings", null);
        assertUnauthorizedApiError("/api/v1/payments", "Basic dXNlcjpwYXNz");
        assertUnauthorizedApiError("/api/v1/auth/me", "Bearer not.a.jwt");

        String wrongSecretToken = signToken(
                "42",
                "CUSTOMER",
                "different-secret-key-that-is-also-at-least-32-bytes",
                Instant.now().plusSeconds(3600)
        );
        assertUnauthorizedApiError("/api/v1/bookings", "Bearer " + wrongSecretToken);

        String expiredToken = signToken("42", "CUSTOMER", jwtSecret, Instant.now().minusSeconds(60));
        assertUnauthorizedApiError("/api/v1/bookings", "Bearer " + expiredToken);
        assertThat(LAST_REQUEST.get()).isNull();
    }

    private void assertUnauthorizedApiError(String path, String authHeader) {
        WebTestClient.RequestHeadersSpec<?> spec = webTestClient.get().uri(path);
        if (authHeader != null) {
            spec = spec.header(HttpHeaders.AUTHORIZATION, authHeader);
        }
        spec.exchange()
                .expectStatus().isEqualTo(HttpStatus.UNAUTHORIZED)
                .expectBody()
                .jsonPath("$.status").isEqualTo(401)
                .jsonPath("$.error").isEqualTo("Unauthorized")
                .jsonPath("$.path").isEqualTo(path)
                .jsonPath("$.message").isNotEmpty()
                .jsonPath("$.timestamp").isNotEmpty();
    }

    private String signToken(String subject, String role, String secret, Instant expiresAt) {
        SecretKey key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        return Jwts.builder()
                .subject(subject)
                .claim("email", "user@example.com")
                .claim("role", role)
                .issuedAt(Date.from(Instant.now().minusSeconds(120)))
                .expiration(Date.from(expiresAt))
                .signWith(key, Jwts.SIG.HS256)
                .compact();
    }

    private static void handleRequest(HttpExchange exchange) throws IOException {
        Map<String, String> headers = new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        exchange.getRequestHeaders().forEach((k, v) -> {
            if (!v.isEmpty()) {
                headers.put(k, v.get(0));
            }
        });
        LAST_REQUEST.set(new RecordedRequest(exchange.getRequestMethod(), exchange.getRequestURI().getPath(), headers));

        byte[] body = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, body.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(body);
        }
    }

    private record RecordedRequest(String method, String path, Map<String, String> headers) {
    }
}
