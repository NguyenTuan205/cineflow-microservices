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
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.autoconfigure.web.reactive.AutoConfigureWebTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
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

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "management.zipkin.tracing.export.enabled=false"
)
@AutoConfigureWebTestClient
@AutoConfigureObservability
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
        assertPublicRequestStripsSpoofedHeaders(HttpMethod.POST, "/api/v1/auth/login");
        assertPublicRequestStripsSpoofedHeaders(HttpMethod.GET, "/api/v1/movies");
    }

    @Test
    void shouldVerifyJwtAndInjectIdentityHeadersOnProtectedRoutes() {
        String token = signToken("42", "CUSTOMER", jwtSecret, Instant.now().plusSeconds(3600));

        assertProtectedRouteInjectsIdentity(HttpMethod.GET, "/api/v1/auth/me", token, "42", "CUSTOMER");
        assertProtectedRouteInjectsIdentity(HttpMethod.POST, "/api/v1/bookings", token, "42", "CUSTOMER");
        assertProtectedRouteInjectsIdentity(HttpMethod.POST, "/api/v1/payments", token, "42", "CUSTOMER");
    }

    private void assertPublicRequestStripsSpoofedHeaders(HttpMethod method, String path) {
        webTestClient.method(method)
                .uri(path)
                .header("X-User-Id", "999")
                .header("X-User-Role", "ADMIN")
                .exchange()
                .expectStatus().isOk();

        RecordedRequest recorded = LAST_REQUEST.get();
        assertThat(recorded).isNotNull();
        assertThat(recorded.path()).isEqualTo(path);
        assertThat(recorded.headers()).doesNotContainKey("X-User-Id");
        assertThat(recorded.headers()).doesNotContainKey("X-User-Role");
    }

    private void assertProtectedRouteInjectsIdentity(
            HttpMethod method,
            String path,
            String token,
            String expectedUserId,
            String expectedRole
    ) {
        webTestClient.method(method)
                .uri(path)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .header("X-User-Id", "999")
                .header("X-User-Role", "ADMIN")
                .exchange()
                .expectStatus().isOk();

        RecordedRequest recorded = LAST_REQUEST.get();
        assertThat(recorded).isNotNull();
        assertThat(recorded.path()).isEqualTo(path);
        assertThat(recorded.headers().get("X-User-Id")).isEqualTo(expectedUserId);
        assertThat(recorded.headers().get("X-User-Role")).isEqualTo(expectedRole);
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

    @Test
    void shouldAllowPublicCatalogReadsAndActuatorHealthWithoutJwt() {
        assertPublicRequestStripsSpoofedHeaders(HttpMethod.GET, "/api/v1/theaters");
        assertPublicRequestStripsSpoofedHeaders(HttpMethod.GET, "/api/v1/showtimes/1/seats");

        webTestClient.get()
                .uri("/actuator/health")
                .exchange()
                .expectStatus().isOk();
    }

    @Test
    void shouldEnforceAdminRoleOnCatalogMutations() {
        webTestClient.post()
                .uri("/api/v1/movies")
                .exchange()
                .expectStatus().isEqualTo(HttpStatus.UNAUTHORIZED)
                .expectBody()
                .jsonPath("$.status").isEqualTo(401)
                .jsonPath("$.path").isEqualTo("/api/v1/movies");

        String customerToken = signToken("42", "CUSTOMER", jwtSecret, Instant.now().plusSeconds(3600));
        assertForbiddenApiError(HttpMethod.POST, "/api/v1/movies", customerToken);
        assertForbiddenApiError(HttpMethod.PUT, "/api/v1/theaters/1", customerToken);
        assertForbiddenApiError(HttpMethod.DELETE, "/api/v1/showtimes/1", customerToken);
        assertThat(LAST_REQUEST.get()).isNull();

        String adminToken = signToken("1", "ADMIN", jwtSecret, Instant.now().plusSeconds(3600));
        assertProtectedRouteInjectsIdentity(HttpMethod.POST, "/api/v1/movies", adminToken, "1", "ADMIN");
        assertProtectedRouteInjectsIdentity(HttpMethod.PUT, "/api/v1/theaters/1", adminToken, "1", "ADMIN");
        assertProtectedRouteInjectsIdentity(HttpMethod.DELETE, "/api/v1/showtimes/1", adminToken, "1", "ADMIN");
    }

    @Test
    void shouldBlockInternalRoutesEvenWithAdminJwt() {
        String adminToken = signToken("1", "ADMIN", jwtSecret, Instant.now().plusSeconds(3600));

        assertForbiddenApiError(HttpMethod.POST, "/internal/showtimes/1/seats/hold", null);
        assertForbiddenApiError(HttpMethod.POST, "/internal/showtimes/1/seats/hold", adminToken);
        assertThat(LAST_REQUEST.get()).isNull();
    }

    @Test
    void shouldPropagateW3cTraceparentDownstreamWithSameTraceId() {
        String incomingTraceId = "4bf92f3577b34da6a3ce929d0e0e4736";
        String incomingTraceparent = "00-" + incomingTraceId + "-00f067aa0ba902b7-01";

        webTestClient.get()
                .uri("/api/v1/movies")
                .header("traceparent", incomingTraceparent)
                .exchange()
                .expectStatus().isOk();

        RecordedRequest recorded = LAST_REQUEST.get();
        assertThat(recorded).isNotNull();
        String downstreamTraceparent = recorded.headers().get("traceparent");
        assertThat(downstreamTraceparent).isNotNull();
        assertThat(downstreamTraceparent).startsWith("00-" + incomingTraceId + "-");
        assertThat(downstreamTraceparent).isNotEqualTo(incomingTraceparent);

        LAST_REQUEST.set(null);
        webTestClient.get()
                .uri("/api/v1/movies")
                .exchange()
                .expectStatus().isOk();

        RecordedRequest generated = LAST_REQUEST.get();
        assertThat(generated).isNotNull();
        assertThat(generated.headers().get("traceparent"))
                .matches("^00-[0-9a-f]{32}-[0-9a-f]{16}-0[01]$");
    }

    @Test
    void shouldReturnCorsHeadersOnPreflightOptionsRequest() {
        webTestClient.options()
                .uri("http://localhost/api/v1/bookings")
                .header(HttpHeaders.ORIGIN, "http://localhost:5173")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "Authorization, Content-Type, Idempotency-Key")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:5173")
                .expectHeader().value(HttpHeaders.ACCESS_CONTROL_ALLOW_METHODS, methods ->
                        assertThat(methods).contains("POST"))
                .expectHeader().value(HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS, headers ->
                        assertThat(headers).contains("Authorization", "Content-Type", "Idempotency-Key"));
    }

    @Test
    void shouldExposeRateLimitHeadersOnCrossOriginRequest() {
        webTestClient.get()
                .uri("http://localhost/api/v1/movies")
                .header(HttpHeaders.ORIGIN, "http://localhost:5173")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:5173")
                .expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true")
                .expectHeader().value(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS, exposed ->
                        assertThat(exposed).contains(
                                "X-RateLimit-Remaining",
                                "X-RateLimit-Replenish-Rate",
                                "X-RateLimit-Burst-Capacity"
                        ));
    }

    private void assertForbiddenApiError(HttpMethod method, String path, String token) {
        assertApiError(method, path, token != null ? "Bearer " + token : null, HttpStatus.FORBIDDEN);
    }

    private void assertUnauthorizedApiError(String path, String authHeader) {
        assertApiError(HttpMethod.GET, path, authHeader, HttpStatus.UNAUTHORIZED);
    }

    private void assertApiError(HttpMethod method, String path, String authHeader, HttpStatus expectedStatus) {
        WebTestClient.RequestHeadersSpec<?> spec = webTestClient.method(method).uri(path);
        if (authHeader != null) {
            spec = spec.header(HttpHeaders.AUTHORIZATION, authHeader);
        }
        spec.exchange()
                .expectStatus().isEqualTo(expectedStatus)
                .expectBody()
                .jsonPath("$.status").isEqualTo(expectedStatus.value())
                .jsonPath("$.error").isEqualTo(expectedStatus.getReasonPhrase())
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
