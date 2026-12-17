package com.cineflow.auth.integration;

import com.cineflow.auth.config.AdminSeedRunner;
import com.cineflow.auth.repository.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class AuthIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private AdminSeedRunner adminSeedRunner;

    @Autowired
    private UserRepository userRepository;

    @Value("${jwt.secret}")
    private String jwtSecret;

    @Test
    void shouldRegisterCustomerIgnoreSuppliedRoleAndReturnValidJwt() {
        ResponseEntity<JsonNode> response = postAuth("/api/v1/auth/register", Map.of(
                "email", "alice@example.com",
                "password", "Password123!",
                "fullName", "Alice Nguyen",
                "role", "ADMIN"
        ));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        JsonNode body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.get("tokenType").asText()).isEqualTo("Bearer");
        assertThat(body.get("expiresIn").asLong()).isEqualTo(86400L);

        JsonNode user = body.get("user");
        assertThat(user).isNotNull();
        assertThat(user.get("id").asLong()).isPositive();
        assertThat(user.get("email").asText()).isEqualTo("alice@example.com");
        assertThat(user.get("fullName").asText()).isEqualTo("Alice Nguyen");
        assertThat(user.get("role").asText()).isEqualTo("CUSTOMER");
        assertThat(user.has("passwordHash")).isFalse();
        assertThat(user.has("password")).isFalse();

        String token = body.get("accessToken").asText();
        assertThat(token).isNotBlank();

        Claims claims = parseClaims(token);
        assertThat(claims.getSubject()).isEqualTo(String.valueOf(user.get("id").asLong()));
        assertThat(claims.get("email", String.class)).isEqualTo("alice@example.com");
        assertThat(claims.get("role", String.class)).isEqualTo("CUSTOMER");
        assertThat(claims.getIssuedAt()).isNotNull();
        assertThat(claims.getExpiration()).isAfter(claims.getIssuedAt());
    }

    @Test
    void shouldReturnConflictApiErrorWhenEmailAlreadyRegistered() {
        ResponseEntity<JsonNode> firstResponse = postAuth("/api/v1/auth/register", Map.of(
                "email", "dup@example.com",
                "password", "Password123!",
                "fullName", "First User"
        ));
        assertThat(firstResponse.getStatusCode()).isEqualTo(HttpStatus.CREATED);

        ResponseEntity<JsonNode> duplicateResponse = postAuth("/api/v1/auth/register", Map.of(
                "email", "DUP@example.com",
                "password", "Password123!",
                "fullName", "Second User"
        ));

        assertThat(duplicateResponse.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        JsonNode body = duplicateResponse.getBody();
        assertThat(body).isNotNull();
        assertThat(body.get("status").asInt()).isEqualTo(409);
        assertThat(body.get("error").asText()).isEqualTo("Conflict");
        assertThat(body.get("path").asText()).isEqualTo("/api/v1/auth/register");
        assertThat(body.get("message").asText()).isNotBlank();
        assertThat(body.get("timestamp").asText()).isNotBlank();
    }

    @Test
    void shouldReturnBadRequestApiErrorWhenRegisterPayloadInvalid() {
        ResponseEntity<JsonNode> response = postAuth("/api/v1/auth/register", Map.of(
                "email", "not-an-email",
                "password", "short",
                "fullName", ""
        ));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        JsonNode body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.get("status").asInt()).isEqualTo(400);
        assertThat(body.get("error").asText()).isEqualTo("Bad Request");
        assertThat(body.get("path").asText()).isEqualTo("/api/v1/auth/register");
        assertThat(body.get("message").asText()).isNotBlank();
    }

    @Test
    void shouldLoginWithValidCredentialsAndReturnValidJwt() {
        ResponseEntity<JsonNode> registerResponse = postAuth("/api/v1/auth/register", Map.of(
                "email", "login@example.com",
                "password", "Password123!",
                "fullName", "Login User"
        ));
        assertThat(registerResponse.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        long userId = registerResponse.getBody().get("user").get("id").asLong();

        ResponseEntity<JsonNode> loginResponse = postAuth("/api/v1/auth/login", Map.of(
                "email", "LOGIN@example.com",
                "password", "Password123!"
        ));

        assertThat(loginResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode body = loginResponse.getBody();
        assertThat(body).isNotNull();
        assertThat(body.get("tokenType").asText()).isEqualTo("Bearer");
        assertThat(body.get("expiresIn").asLong()).isEqualTo(86400L);
        assertThat(body.get("user").get("id").asLong()).isEqualTo(userId);
        assertThat(body.get("user").get("email").asText()).isEqualTo("login@example.com");
        assertThat(body.get("user").get("role").asText()).isEqualTo("CUSTOMER");

        Claims claims = parseClaims(body.get("accessToken").asText());
        assertThat(claims.getSubject()).isEqualTo(String.valueOf(userId));
        assertThat(claims.get("email", String.class)).isEqualTo("login@example.com");
        assertThat(claims.get("role", String.class)).isEqualTo("CUSTOMER");
    }

    @Test
    void shouldReturnUnauthorizedApiErrorWhenCredentialsAreInvalid() {
        postAuth("/api/v1/auth/register", Map.of(
                "email", "wrongpass@example.com",
                "password", "Password123!",
                "fullName", "Wrong Pass User"
        ));

        ResponseEntity<JsonNode> wrongPasswordResponse = postAuth("/api/v1/auth/login", Map.of(
                "email", "wrongpass@example.com",
                "password", "WrongPass999!"
        ));
        assertThat(wrongPasswordResponse.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(wrongPasswordResponse.getBody().get("status").asInt()).isEqualTo(401);
        assertThat(wrongPasswordResponse.getBody().get("error").asText()).isEqualTo("Unauthorized");
        assertThat(wrongPasswordResponse.getBody().get("path").asText()).isEqualTo("/api/v1/auth/login");

        ResponseEntity<JsonNode> unknownEmailResponse = postAuth("/api/v1/auth/login", Map.of(
                "email", "missing@example.com",
                "password", "Password123!"
        ));
        assertThat(unknownEmailResponse.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(unknownEmailResponse.getBody().get("status").asInt()).isEqualTo(401);
        assertThat(unknownEmailResponse.getBody().get("message").asText())
                .isEqualTo(wrongPasswordResponse.getBody().get("message").asText());
    }

    @Test
    void shouldSeedAdminUserOnStartupAndAllowAdminLogin() {
        ResponseEntity<JsonNode> loginResponse = postAuth("/api/v1/auth/login", Map.of(
                "email", "admin@cineflow.local",
                "password", "Admin123!"
        ));

        assertThat(loginResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode body = loginResponse.getBody();
        assertThat(body).isNotNull();
        assertThat(body.get("user").get("email").asText()).isEqualTo("admin@cineflow.local");
        assertThat(body.get("user").get("role").asText()).isEqualTo("ADMIN");

        Claims claims = parseClaims(body.get("accessToken").asText());
        assertThat(claims.get("role", String.class)).isEqualTo("ADMIN");
    }

    @Test
    void shouldNotDuplicateAdminUserWhenSeedRunnerRunsRepeatedly() {
        adminSeedRunner.run(null);
        adminSeedRunner.run(null);

        long adminCount = userRepository.findAll().stream()
                .filter(u -> "admin@cineflow.local".equals(u.getEmail()))
                .count();
        assertThat(adminCount).isEqualTo(1L);
    }

    @Test
    void shouldReturnCurrentUserProfileWhenXUserIdHeaderProvided() {
        ResponseEntity<JsonNode> registerResponse = postAuth("/api/v1/auth/register", Map.of(
                "email", "me@example.com",
                "password", "Password123!",
                "fullName", "Me User"
        ));
        assertThat(registerResponse.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        long userId = registerResponse.getBody().get("user").get("id").asLong();

        HttpHeaders headers = new HttpHeaders();
        headers.set("X-User-Id", String.valueOf(userId));
        ResponseEntity<JsonNode> meResponse = restTemplate.exchange(
                "/api/v1/auth/me",
                HttpMethod.GET,
                new HttpEntity<>(headers),
                JsonNode.class
        );

        assertThat(meResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode body = meResponse.getBody();
        assertThat(body).isNotNull();
        assertThat(body.get("id").asLong()).isEqualTo(userId);
        assertThat(body.get("email").asText()).isEqualTo("me@example.com");
        assertThat(body.get("fullName").asText()).isEqualTo("Me User");
        assertThat(body.get("role").asText()).isEqualTo("CUSTOMER");
        assertThat(body.get("createdAt").asText()).isNotBlank();
        assertThat(body.has("passwordHash")).isFalse();
    }

    @Test
    void shouldReturnNotFoundOrBadRequestApiErrorOnInvalidMeRequest() {
        HttpHeaders notFoundHeaders = new HttpHeaders();
        notFoundHeaders.set("X-User-Id", "999999");
        ResponseEntity<JsonNode> notFoundResponse = restTemplate.exchange(
                "/api/v1/auth/me",
                HttpMethod.GET,
                new HttpEntity<>(notFoundHeaders),
                JsonNode.class
        );
        assertThat(notFoundResponse.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(notFoundResponse.getBody().get("status").asInt()).isEqualTo(404);
        assertThat(notFoundResponse.getBody().get("path").asText()).isEqualTo("/api/v1/auth/me");

        ResponseEntity<JsonNode> missingHeaderResponse = restTemplate.getForEntity("/api/v1/auth/me", JsonNode.class);
        assertThat(missingHeaderResponse.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(missingHeaderResponse.getBody().get("status").asInt()).isEqualTo(400);
        assertThat(missingHeaderResponse.getBody().get("path").asText()).isEqualTo("/api/v1/auth/me");
    }

    private ResponseEntity<JsonNode> postAuth(String path, Map<String, Object> payload) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        return restTemplate.postForEntity(path, new HttpEntity<>(payload, headers), JsonNode.class);
    }

    private Claims parseClaims(String token) {
        SecretKey key = Keys.hmacShaKeyFor(jwtSecret.getBytes(StandardCharsets.UTF_8));
        return Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload();
    }
}
