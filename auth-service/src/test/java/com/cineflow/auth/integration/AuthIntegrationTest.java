package com.cineflow.auth.integration;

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

    @Value("${jwt.secret}")
    private String jwtSecret;

    @Test
    void shouldRegisterCustomerIgnoreSuppliedRoleAndReturnValidJwt() {
        Map<String, Object> payload = Map.of(
                "email", "alice@example.com",
                "password", "Password123!",
                "fullName", "Alice Nguyen",
                "role", "ADMIN"
        );

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);

        ResponseEntity<JsonNode> response = restTemplate.postForEntity(
                "/api/v1/auth/register",
                new HttpEntity<>(payload, headers),
                JsonNode.class
        );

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

        SecretKey key = Keys.hmacShaKeyFor(jwtSecret.getBytes(StandardCharsets.UTF_8));
        Claims claims = Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload();
        assertThat(claims.getSubject()).isEqualTo(String.valueOf(user.get("id").asLong()));
        assertThat(claims.get("email", String.class)).isEqualTo("alice@example.com");
        assertThat(claims.get("role", String.class)).isEqualTo("CUSTOMER");
        assertThat(claims.getIssuedAt()).isNotNull();
        assertThat(claims.getExpiration()).isAfter(claims.getIssuedAt());
    }

    @Test
    void shouldReturnConflictApiErrorWhenEmailAlreadyRegistered() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);

        Map<String, Object> first = Map.of(
                "email", "dup@example.com",
                "password", "Password123!",
                "fullName", "First User"
        );
        ResponseEntity<JsonNode> firstResponse = restTemplate.postForEntity(
                "/api/v1/auth/register",
                new HttpEntity<>(first, headers),
                JsonNode.class
        );
        assertThat(firstResponse.getStatusCode()).isEqualTo(HttpStatus.CREATED);

        Map<String, Object> second = Map.of(
                "email", "DUP@example.com",
                "password", "Password123!",
                "fullName", "Second User"
        );
        ResponseEntity<JsonNode> duplicateResponse = restTemplate.postForEntity(
                "/api/v1/auth/register",
                new HttpEntity<>(second, headers),
                JsonNode.class
        );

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
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);

        Map<String, Object> invalid = Map.of(
                "email", "not-an-email",
                "password", "short",
                "fullName", ""
        );
        ResponseEntity<JsonNode> response = restTemplate.postForEntity(
                "/api/v1/auth/register",
                new HttpEntity<>(invalid, headers),
                JsonNode.class
        );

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
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);

        Map<String, Object> registerPayload = Map.of(
                "email", "login@example.com",
                "password", "Password123!",
                "fullName", "Login User"
        );
        ResponseEntity<JsonNode> registerResponse = restTemplate.postForEntity(
                "/api/v1/auth/register",
                new HttpEntity<>(registerPayload, headers),
                JsonNode.class
        );
        assertThat(registerResponse.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        long userId = registerResponse.getBody().get("user").get("id").asLong();

        Map<String, Object> loginPayload = Map.of(
                "email", "LOGIN@example.com",
                "password", "Password123!"
        );
        ResponseEntity<JsonNode> loginResponse = restTemplate.postForEntity(
                "/api/v1/auth/login",
                new HttpEntity<>(loginPayload, headers),
                JsonNode.class
        );

        assertThat(loginResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode body = loginResponse.getBody();
        assertThat(body).isNotNull();
        assertThat(body.get("tokenType").asText()).isEqualTo("Bearer");
        assertThat(body.get("expiresIn").asLong()).isEqualTo(86400L);
        assertThat(body.get("user").get("id").asLong()).isEqualTo(userId);
        assertThat(body.get("user").get("email").asText()).isEqualTo("login@example.com");
        assertThat(body.get("user").get("role").asText()).isEqualTo("CUSTOMER");

        SecretKey key = Keys.hmacShaKeyFor(jwtSecret.getBytes(StandardCharsets.UTF_8));
        Claims claims = Jwts.parser().verifyWith(key).build()
                .parseSignedClaims(body.get("accessToken").asText())
                .getPayload();
        assertThat(claims.getSubject()).isEqualTo(String.valueOf(userId));
        assertThat(claims.get("email", String.class)).isEqualTo("login@example.com");
        assertThat(claims.get("role", String.class)).isEqualTo("CUSTOMER");
    }

    @Test
    void shouldReturnUnauthorizedApiErrorWhenCredentialsAreInvalid() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);

        Map<String, Object> registerPayload = Map.of(
                "email", "wrongpass@example.com",
                "password", "Password123!",
                "fullName", "Wrong Pass User"
        );
        restTemplate.postForEntity("/api/v1/auth/register", new HttpEntity<>(registerPayload, headers), JsonNode.class);

        ResponseEntity<JsonNode> wrongPasswordResponse = restTemplate.postForEntity(
                "/api/v1/auth/login",
                new HttpEntity<>(Map.of("email", "wrongpass@example.com", "password", "WrongPass999!"), headers),
                JsonNode.class
        );
        assertThat(wrongPasswordResponse.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(wrongPasswordResponse.getBody().get("status").asInt()).isEqualTo(401);
        assertThat(wrongPasswordResponse.getBody().get("error").asText()).isEqualTo("Unauthorized");
        assertThat(wrongPasswordResponse.getBody().get("path").asText()).isEqualTo("/api/v1/auth/login");

        ResponseEntity<JsonNode> unknownEmailResponse = restTemplate.postForEntity(
                "/api/v1/auth/login",
                new HttpEntity<>(Map.of("email", "missing@example.com", "password", "Password123!"), headers),
                JsonNode.class
        );
        assertThat(unknownEmailResponse.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(unknownEmailResponse.getBody().get("status").asInt()).isEqualTo(401);
        assertThat(unknownEmailResponse.getBody().get("message").asText())
                .isEqualTo(wrongPasswordResponse.getBody().get("message").asText());
    }
}
