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
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Shared Testcontainers and in-JVM multi-service harness for end-to-end tests.
 * Boots real PostgreSQL (4 service DBs), Redis, and Kafka containers alongside all
 * six CineFlow Spring Boot services on dynamic ports.
 */
public abstract class AbstractE2ETest {

    protected static final String JWT_SECRET = "cineflow-e2e-jwt-secret-key-at-least-32-bytes-long";
    protected static final String ADMIN_EMAIL = "admin@cineflow.local";
    protected static final String ADMIN_PASSWORD = "Admin123!";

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

        AUTH_CTX = startService(AuthServiceApplication.class, "auth-service", WebApplicationType.SERVLET, Map.of());
        AUTH_PORT = portOf(AUTH_CTX);

        SHOWTIME_CTX = startService(ShowtimeServiceApplication.class, "showtime-service", WebApplicationType.SERVLET,
                servletNoSecurityProps());
        SHOWTIME_PORT = portOf(SHOWTIME_CTX);

        Map<String, Object> bookingProps = new HashMap<>(servletNoSecurityProps());
        bookingProps.put("SHOWTIME_SERVICE_URL", "http://localhost:" + SHOWTIME_PORT);
        bookingProps.put("booking.outbox.relay.poll-interval", "200ms");
        BOOKING_CTX = startService(BookingServiceApplication.class, "booking-service", WebApplicationType.SERVLET, bookingProps);
        BOOKING_PORT = portOf(BOOKING_CTX);

        Map<String, Object> paymentProps = new HashMap<>(servletNoSecurityProps());
        paymentProps.put("payment.outbox.relay.poll-interval", "200ms");
        PAYMENT_CTX = startService(PaymentServiceApplication.class, "payment-service", WebApplicationType.SERVLET, paymentProps);
        PAYMENT_PORT = portOf(PAYMENT_CTX);

        NOTIFICATION_CTX = startService(NotificationServiceApplication.class, "notification-service", WebApplicationType.SERVLET, Map.of(
                "spring.autoconfigure.exclude",
                String.join(",",
                        "org.springframework.cloud.gateway.config.GatewayClassPathWarningAutoConfiguration",
                        "org.springframework.cloud.gateway.config.GatewayRedisAutoConfiguration",
                        "org.springframework.cloud.gateway.config.GatewayMetricsAutoConfiguration",
                        "org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration",
                        "org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration",
                        "org.springframework.boot.autoconfigure.security.reactive.ReactiveSecurityAutoConfiguration",
                        "org.springframework.boot.autoconfigure.security.reactive.ReactiveUserDetailsServiceAutoConfiguration",
                        "org.springframework.boot.actuate.autoconfigure.security.servlet.ManagementWebSecurityAutoConfiguration",
                        "org.springframework.boot.actuate.autoconfigure.security.reactive.ReactiveManagementWebSecurityAutoConfiguration",
                        "org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration",
                        "org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration",
                        "org.springframework.boot.autoconfigure.flyway.FlywayAutoConfiguration"
                )
        ));
        NOTIFICATION_PORT = portOf(NOTIFICATION_CTX);

        GATEWAY_CTX = startService(ApiGatewayApplication.class, "api-gateway", WebApplicationType.REACTIVE, Map.of(
                "AUTH_SERVICE_URL", "http://localhost:" + AUTH_PORT,
                "SHOWTIME_SERVICE_URL", "http://localhost:" + SHOWTIME_PORT,
                "BOOKING_SERVICE_URL", "http://localhost:" + BOOKING_PORT,
                "PAYMENT_SERVICE_URL", "http://localhost:" + PAYMENT_PORT,
                "spring.autoconfigure.exclude",
                String.join(",",
                        "org.springframework.cloud.gateway.config.GatewayClassPathWarningAutoConfiguration",
                        "org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration",
                        "org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration",
                        "org.springframework.boot.autoconfigure.security.reactive.ReactiveSecurityAutoConfiguration",
                        "org.springframework.boot.autoconfigure.security.reactive.ReactiveUserDetailsServiceAutoConfiguration",
                        "org.springframework.boot.actuate.autoconfigure.security.servlet.ManagementWebSecurityAutoConfiguration",
                        "org.springframework.boot.actuate.autoconfigure.security.reactive.ReactiveManagementWebSecurityAutoConfiguration",
                        "org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration",
                        "org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration",
                        "org.springframework.boot.autoconfigure.flyway.FlywayAutoConfiguration",
                        "org.springframework.boot.autoconfigure.kafka.KafkaAutoConfiguration"
                )
        ));
        GATEWAY_PORT = portOf(GATEWAY_CTX);

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            List.of(GATEWAY_CTX, NOTIFICATION_CTX, PAYMENT_CTX, BOOKING_CTX, SHOWTIME_CTX, AUTH_CTX)
                    .forEach(ConfigurableApplicationContext::close);
        }));
    }

    private static Map<String, Object> servletNoSecurityProps() {
        return Map.of(
                "spring.autoconfigure.exclude",
                String.join(",",
                        "org.springframework.cloud.gateway.config.GatewayClassPathWarningAutoConfiguration",
                        "org.springframework.cloud.gateway.config.GatewayRedisAutoConfiguration",
                        "org.springframework.cloud.gateway.config.GatewayMetricsAutoConfiguration",
                        "org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration",
                        "org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration",
                        "org.springframework.boot.autoconfigure.security.reactive.ReactiveSecurityAutoConfiguration",
                        "org.springframework.boot.autoconfigure.security.reactive.ReactiveUserDetailsServiceAutoConfiguration",
                        "org.springframework.boot.actuate.autoconfigure.security.servlet.ManagementWebSecurityAutoConfiguration",
                        "org.springframework.boot.actuate.autoconfigure.security.reactive.ReactiveManagementWebSecurityAutoConfiguration"
                )
        );
    }

    private static ConfigurableApplicationContext startService(
            Class<?> appClass,
            String serviceDir,
            WebApplicationType webType,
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

        Path migrationDir = resolveOptionalRepoPath(serviceDir + "/src/main/resources/db/migration");
        if (migrationDir != null) {
            props.put("spring.flyway.locations", "filesystem:" + migrationDir.toAbsolutePath());
        }

        if (webType == WebApplicationType.SERVLET) {
            props.put("spring.cloud.gateway.enabled", "false");
            props.put("spring.autoconfigure.exclude", String.join(",",
                    "org.springframework.cloud.gateway.config.GatewayClassPathWarningAutoConfiguration",
                    "org.springframework.cloud.gateway.config.GatewayRedisAutoConfiguration",
                    "org.springframework.cloud.gateway.config.GatewayMetricsAutoConfiguration"
            ));
        }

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
        if (bearerToken != null) {
            spec = spec.header(HttpHeaders.AUTHORIZATION, "Bearer " + bearerToken);
        }
        if (extraHeaders != null) {
            for (var entry : extraHeaders.entrySet()) {
                spec = spec.header(entry.getKey(), entry.getValue());
            }
        }
        return spec.body(body).exchange((req, res) -> {
            String rawBody = new String(res.getBody().readAllBytes());
            return new HttpResult(res.getStatusCode().value(), parseJsonQuietly(rawBody), rawBody);
        });
    }

    protected static HttpResult getJson(String url, String bearerToken) {
        var spec = HTTP.get().uri(url);
        if (bearerToken != null) {
            spec = spec.header(HttpHeaders.AUTHORIZATION, "Bearer " + bearerToken);
        }
        return spec.exchange((req, res) -> {
            String rawBody = new String(res.getBody().readAllBytes());
            return new HttpResult(res.getStatusCode().value(), parseJsonQuietly(rawBody), rawBody);
        });
    }

    protected static String loginAsAdmin() {
        HttpResult res = postJson(
                gatewayUrl("/api/v1/auth/login"),
                Map.of("email", ADMIN_EMAIL, "password", ADMIN_PASSWORD),
                null,
                Map.of()
        );
        if (res.status() != 200) {
            throw new IllegalStateException("Admin login failed: " + res.status() + " " + res.rawBody());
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

    protected record HttpResult(int status, JsonNode json, String rawBody) {
    }

    protected record AuthSession(long userId, String token) {
    }
}
