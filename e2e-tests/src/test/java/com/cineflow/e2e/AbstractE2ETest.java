package com.cineflow.e2e;

import com.cineflow.auth.AuthServiceApplication;
import com.cineflow.booking.BookingServiceApplication;
import com.cineflow.gateway.ApiGatewayApplication;
import com.cineflow.notification.NotificationServiceApplication;
import com.cineflow.payment.PaymentServiceApplication;
import com.cineflow.showtime.ShowtimeServiceApplication;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.MountableFile;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Shared Testcontainers and in-JVM multi-service harness for end-to-end tests.
 * Boots real PostgreSQL (4 service DBs), Redis, and Kafka containers alongside all
 * six CineFlow Spring Boot services on dynamic ports.
 */
public abstract class AbstractE2ETest {

    protected static final String JWT_SECRET = "cineflow-e2e-jwt-secret-key-at-least-32-bytes-long";
    protected static final String ADMIN_EMAIL = "admin@cineflow.local";
    protected static final String ADMIN_PASSWORD = "Admin123!";

    private static final List<String> GATEWAY_WARNING_EXCLUDE = List.of(
            "org.springframework.cloud.gateway.config.GatewayClassPathWarningAutoConfiguration"
    );
    private static final List<String> GATEWAY_SERVLET_EXCLUDES = List.of(
            "org.springframework.cloud.gateway.config.GatewayRedisAutoConfiguration",
            "org.springframework.cloud.gateway.config.GatewayMetricsAutoConfiguration"
    );
    private static final List<String> SECURITY_EXCLUDES = List.of(
            "org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration",
            "org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration",
            "org.springframework.boot.autoconfigure.security.reactive.ReactiveSecurityAutoConfiguration",
            "org.springframework.boot.autoconfigure.security.reactive.ReactiveUserDetailsServiceAutoConfiguration",
            "org.springframework.boot.actuate.autoconfigure.security.servlet.ManagementWebSecurityAutoConfiguration",
            "org.springframework.boot.actuate.autoconfigure.security.reactive.ReactiveManagementWebSecurityAutoConfiguration"
    );
    private static final List<String> JPA_EXCLUDES = List.of(
            "org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration",
            "org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration",
            "org.springframework.boot.autoconfigure.flyway.FlywayAutoConfiguration"
    );

    protected static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withUsername("cineflow")
            .withPassword("cineflow123")
            .withCopyFileToContainer(
                    MountableFile.forHostPath(resolveRepoPath("infra/postgres/init-databases.sql")),
                    "/docker-entrypoint-initdb.d/init-databases.sql"
            );

    protected static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine")
            .withExposedPorts(6379);

    protected static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka-native:3.8.0");

    protected static final ConfigurableApplicationContext AUTH_CTX;
    protected static final ConfigurableApplicationContext SHOWTIME_CTX;
    protected static final ConfigurableApplicationContext BOOKING_CTX;
    protected static final ConfigurableApplicationContext PAYMENT_CTX;
    protected static final ConfigurableApplicationContext NOTIFICATION_CTX;
    protected static final ConfigurableApplicationContext GATEWAY_CTX;

    protected static final int AUTH_PORT;
    protected static final int SHOWTIME_PORT;
    protected static final int BOOKING_PORT;
    protected static final int PAYMENT_PORT;
    protected static final int NOTIFICATION_PORT;
    protected static final int GATEWAY_PORT;

    protected static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    protected static final RestClient HTTP = RestClient.create();

    static {
        POSTGRES.start();
        REDIS.start();
        KAFKA.start();

        AUTH_CTX = startService(AuthServiceApplication.class, "auth-service", WebApplicationType.SERVLET,
                List.of(), Map.of());
        AUTH_PORT = portOf(AUTH_CTX);

        SHOWTIME_CTX = startService(ShowtimeServiceApplication.class, "showtime-service", WebApplicationType.SERVLET,
                SECURITY_EXCLUDES, Map.of());
        SHOWTIME_PORT = portOf(SHOWTIME_CTX);

        BOOKING_CTX = startService(BookingServiceApplication.class, "booking-service", WebApplicationType.SERVLET,
                SECURITY_EXCLUDES, Map.of(
                        "SHOWTIME_SERVICE_URL", "http://localhost:" + SHOWTIME_PORT,
                        "booking.outbox.relay.poll-interval", "200ms"
                ));
        BOOKING_PORT = portOf(BOOKING_CTX);

        PAYMENT_CTX = startService(PaymentServiceApplication.class, "payment-service", WebApplicationType.SERVLET,
                SECURITY_EXCLUDES, Map.of(
                        "payment.outbox.relay.poll-interval", "200ms"
                ));
        PAYMENT_PORT = portOf(PAYMENT_CTX);

        List<String> notificationExcludes = new ArrayList<>(SECURITY_EXCLUDES);
        notificationExcludes.addAll(JPA_EXCLUDES);
        NOTIFICATION_CTX = startService(NotificationServiceApplication.class, "notification-service", WebApplicationType.SERVLET,
                notificationExcludes, Map.of());
        NOTIFICATION_PORT = portOf(NOTIFICATION_CTX);

        List<String> gatewayExcludes = new ArrayList<>(SECURITY_EXCLUDES);
        gatewayExcludes.addAll(JPA_EXCLUDES);
        gatewayExcludes.add("org.springframework.boot.autoconfigure.kafka.KafkaAutoConfiguration");
        GATEWAY_CTX = startService(ApiGatewayApplication.class, "api-gateway", WebApplicationType.REACTIVE,
                gatewayExcludes, Map.of(
                        "AUTH_SERVICE_URL", "http://localhost:" + AUTH_PORT,
                        "SHOWTIME_SERVICE_URL", "http://localhost:" + SHOWTIME_PORT,
                        "BOOKING_SERVICE_URL", "http://localhost:" + BOOKING_PORT,
                        "PAYMENT_SERVICE_URL", "http://localhost:" + PAYMENT_PORT,
                        "RATE_LIMIT_AUTH_REPLENISH_RATE", "200",
                        "RATE_LIMIT_AUTH_BURST_CAPACITY", "200"
                ));
        GATEWAY_PORT = portOf(GATEWAY_CTX);

        Runtime.getRuntime().addShutdownHook(new Thread(() ->
                List.of(GATEWAY_CTX, NOTIFICATION_CTX, PAYMENT_CTX, BOOKING_CTX, SHOWTIME_CTX, AUTH_CTX)
                        .forEach(ConfigurableApplicationContext::close)
        ));
    }

    private static ConfigurableApplicationContext startService(
            Class<?> appClass,
            String serviceDir,
            WebApplicationType webType,
            List<String> extraExcludes,
            Map<String, Object> extraProps
    ) {
        Map<String, Object> props = new HashMap<>();
        props.put("spring.config.location", "file:" + resolveRepoPath(serviceDir + "/src/main/resources/application.yml").toAbsolutePath());
        props.put("server.port", "0");
        props.put("spring.jmx.enabled", "false");
        props.put("spring.application.admin.enabled", "false");

        props.put("DB_HOST", POSTGRES.getHost());
        props.put("DB_PORT", String.valueOf(POSTGRES.getMappedPort(5432)));
        props.put("DB_USER", POSTGRES.getUsername());
        props.put("DB_PASSWORD", POSTGRES.getPassword());
        props.put("spring.datasource.username", POSTGRES.getUsername());
        props.put("spring.datasource.password", POSTGRES.getPassword());

        String redisHost = REDIS.getHost();
        String redisPort = String.valueOf(REDIS.getMappedPort(6379));
        props.put("REDIS_HOST", redisHost);
        props.put("REDIS_PORT", redisPort);
        props.put("spring.data.redis.host", redisHost);
        props.put("spring.data.redis.port", redisPort);

        String bootstrapServers = KAFKA.getBootstrapServers();
        props.put("KAFKA_BOOTSTRAP_SERVERS", bootstrapServers);
        props.put("spring.kafka.bootstrap-servers", bootstrapServers);

        props.put("JWT_SECRET", JWT_SECRET);
        props.put("management.zipkin.tracing.export.enabled", "false");

        Path migrationDir = resolveOptionalRepoPath(serviceDir + "/src/main/resources/db/migration");
        if (migrationDir != null) {
            props.put("spring.flyway.locations", "filesystem:" + migrationDir.toAbsolutePath());
        }

        List<String> excludes = new ArrayList<>(GATEWAY_WARNING_EXCLUDE);
        if (webType == WebApplicationType.SERVLET) {
            props.put("spring.cloud.gateway.enabled", "false");
            excludes.addAll(GATEWAY_SERVLET_EXCLUDES);
        }
        excludes.addAll(extraExcludes);
        props.put("spring.autoconfigure.exclude", String.join(",", excludes));

        props.putAll(extraProps);

        String[] args = props.entrySet().stream()
                .map(entry -> "--" + entry.getKey() + "=" + entry.getValue())
                .toArray(String[]::new);

        return new SpringApplicationBuilder(appClass)
                .web(webType)
                .run(args);
    }

    private static int portOf(ConfigurableApplicationContext context) {
        Integer port = context.getEnvironment().getProperty("local.server.port", Integer.class);
        if (port == null || port <= 0) {
            throw new IllegalStateException("Could not resolve local.server.port for " + context.getId());
        }
        return port;
    }

    protected static Path resolveRepoPath(String relativePath) {
        Path resolved = resolveOptionalRepoPath(relativePath);
        if (resolved == null) {
            throw new IllegalStateException("Cannot locate repo file: " + relativePath);
        }
        return resolved;
    }

    private static Path resolveOptionalRepoPath(String relativePath) {
        Path direct = Path.of(relativePath);
        if (Files.exists(direct)) {
            return direct;
        }
        Path parent = Path.of("..").resolve(relativePath);
        if (Files.exists(parent)) {
            return parent;
        }
        return null;
    }

    protected static String gatewayUrl(String path) {
        return "http://localhost:" + GATEWAY_PORT + path;
    }

    protected static String notificationUrl(String path) {
        return "http://localhost:" + NOTIFICATION_PORT + path;
    }

    protected static HttpResult postJson(String url, Object body, String bearerToken, Map<String, String> extraHeaders) {
        var spec = HTTP.post()
                .uri(url)
                .contentType(MediaType.APPLICATION_JSON);
        if (extraHeaders != null) {
            for (var entry : extraHeaders.entrySet()) {
                spec = spec.header(entry.getKey(), entry.getValue());
            }
        }
        return executeJson(spec.body(body), bearerToken);
    }

    protected static HttpResult getJson(String url, String bearerToken) {
        return executeJson(HTTP.get().uri(url), bearerToken);
    }

    private static HttpResult executeJson(RestClient.RequestHeadersSpec<?> spec, String bearerToken) {
        if (bearerToken != null) {
            spec = spec.header(HttpHeaders.AUTHORIZATION, "Bearer " + bearerToken);
        }
        return spec.exchange((req, res) -> {
            String rawBody = new String(res.getBody().readAllBytes());
            HttpHeaders responseHeaders = new HttpHeaders();
            responseHeaders.putAll(res.getHeaders());
            return new HttpResult(res.getStatusCode().value(), parseJsonQuietly(rawBody), rawBody, responseHeaders);
        });
    }

    protected static String loginAsAdmin() {
        return login(ADMIN_EMAIL, ADMIN_PASSWORD);
    }

    protected static String login(String email, String password) {
        HttpResult res = postJson(
                gatewayUrl("/api/v1/auth/login"),
                Map.of("email", email, "password", password),
                null,
                Map.of()
        );
        if (res.status() != 200) {
            throw new IllegalStateException("Login failed for " + email + ": " + res.status() + " " + res.rawBody());
        }
        return res.json().get("accessToken").asText();
    }

    protected static AuthSession registerCustomer(String email, String password, String fullName) {
        HttpResult res = postJson(
                gatewayUrl("/api/v1/auth/register"),
                Map.of("email", email, "password", password, "fullName", fullName),
                null,
                Map.of()
        );
        if (res.status() != 201) {
            throw new IllegalStateException("Customer registration failed: " + res.status() + " " + res.rawBody());
        }
        return new AuthSession(
                res.json().get("user").get("id").asLong(),
                res.json().get("accessToken").asText()
        );
    }

    private static JsonNode parseJsonQuietly(String rawBody) {
        if (rawBody == null || rawBody.isBlank()) {
            return null;
        }
        try {
            return OBJECT_MAPPER.readTree(rawBody);
        } catch (IOException ex) {
            return null;
        }
    }

    protected static AuthSession registerAndLoginCustomer(String emailPrefix) {
        String email = emailPrefix + "-" + UUID.randomUUID() + "@cineflow.local";
        AuthSession registered = registerCustomer(email, "Customer123!", "E2E Customer");
        String token = login(email, "Customer123!");
        return new AuthSession(registered.userId(), token);
    }

    protected static ShowtimeSetup createShowtimeWithSeats(String adminToken, BigDecimal basePrice) {
        HttpResult movieRes = postJson(
                gatewayUrl("/api/v1/movies"),
                Map.of(
                        "title", "CineFlow E2E Movie " + UUID.randomUUID(),
                        "durationMinutes", 150,
                        "genre", "Sci-Fi",
                        "releaseDate", "2026-01-15"
                ),
                adminToken,
                Map.of()
        );
        if (movieRes.status() != 201) {
            throw new IllegalStateException("Movie creation failed: " + movieRes.status() + " " + movieRes.rawBody());
        }
        long movieId = movieRes.json().get("id").asLong();

        HttpResult theaterRes = postJson(
                gatewayUrl("/api/v1/theaters"),
                Map.of("name", "CineFlow IMAX " + UUID.randomUUID(), "address", "123 Galaxy Ave"),
                adminToken,
                Map.of()
        );
        if (theaterRes.status() != 201) {
            throw new IllegalStateException("Theater creation failed: " + theaterRes.status() + " " + theaterRes.rawBody());
        }
        long theaterId = theaterRes.json().get("id").asLong();

        HttpResult roomRes = postJson(
                gatewayUrl("/api/v1/theaters/" + theaterId + "/rooms"),
                Map.of("name", "Hall " + UUID.randomUUID().toString().substring(0, 8)),
                adminToken,
                Map.of()
        );
        if (roomRes.status() != 201) {
            throw new IllegalStateException("Room creation failed: " + roomRes.status() + " " + roomRes.rawBody());
        }
        long roomId = roomRes.json().get("id").asLong();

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
        if (showtimeRes.status() != 201) {
            throw new IllegalStateException("Showtime creation failed: " + showtimeRes.status() + " " + showtimeRes.rawBody());
        }
        long showtimeId = showtimeRes.json().get("id").asLong();

        HttpResult seatsRes = getJson(gatewayUrl("/api/v1/showtimes/" + showtimeId + "/seats"), null);
        if (seatsRes.status() != 200) {
            throw new IllegalStateException("Showtime seats lookup failed: " + seatsRes.status() + " " + seatsRes.rawBody());
        }
        List<Long> seatIds = new ArrayList<>();
        for (JsonNode seat : seatsRes.json()) {
            seatIds.add(seat.get("seatId").asLong());
        }
        return new ShowtimeSetup(showtimeId, seatIds);
    }

    protected static String seatStatus(JsonNode seatsArray, long seatId) {
        for (JsonNode seat : seatsArray) {
            if (seat.get("seatId").asLong() == seatId) {
                return seat.get("status").asText();
            }
        }
        throw new AssertionError("Seat not found in response: " + seatId);
    }

    protected static void assertSeatsStatus(long showtimeId, List<Long> seatIds, String expectedStatus) {
        HttpResult seatsRes = getJson(gatewayUrl("/api/v1/showtimes/" + showtimeId + "/seats"), null);
        if (seatsRes.status() != 200) {
            throw new AssertionError("Expected 200 from seats endpoint, got " + seatsRes.status());
        }
        for (Long seatId : seatIds) {
            String actual = seatStatus(seatsRes.json(), seatId);
            if (!expectedStatus.equals(actual)) {
                throw new AssertionError("Expected seat " + seatId + " to be " + expectedStatus + " but was " + actual);
            }
        }
    }

    protected record HttpResult(int status, JsonNode json, String rawBody, HttpHeaders headers) {
    }

    protected record AuthSession(long userId, String token) {
    }

    protected record ShowtimeSetup(long showtimeId, List<Long> seatIds) {
    }
}
