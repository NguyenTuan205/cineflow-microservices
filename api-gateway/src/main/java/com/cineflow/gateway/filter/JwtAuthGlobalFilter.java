package com.cineflow.gateway.filter;

import com.cineflow.gateway.config.JwtProperties;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Set;

@Component
public class JwtAuthGlobalFilter implements GlobalFilter, Ordered {

    public static final String HEADER_USER_ID = "X-User-Id";
    public static final String HEADER_USER_ROLE = "X-User-Role";
    private static final String BEARER_PREFIX = "Bearer ";
    private static final String ADMIN_ROLE = "ADMIN";
    private static final Set<HttpMethod> MUTATING_METHODS = Set.of(HttpMethod.POST, HttpMethod.PUT, HttpMethod.DELETE);

    private final SecretKey signingKey;
    private final ApiErrorWriter apiErrorWriter;

    public JwtAuthGlobalFilter(JwtProperties jwtProperties, ApiErrorWriter apiErrorWriter) {
        this.signingKey = Keys.hmacShaKeyFor(jwtProperties.secret().getBytes(StandardCharsets.UTF_8));
        this.apiErrorWriter = apiErrorWriter;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        ServerHttpRequest request = exchange.getRequest();
        String path = request.getURI().getPath();
        HttpMethod method = request.getMethod();

        ServerHttpRequest.Builder mutatedRequest = request.mutate()
                .headers(headers -> {
                    headers.remove(HEADER_USER_ID);
                    headers.remove(HEADER_USER_ROLE);
                });

        boolean adminOnly = requiresAdminRole(method, path);
        if (!adminOnly && !requiresAuthentication(path)) {
            return chain.filter(exchange.mutate().request(mutatedRequest.build()).build());
        }

        String authHeader = request.getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
        if (!StringUtils.hasText(authHeader) || !authHeader.startsWith(BEARER_PREFIX)) {
            return apiErrorWriter.write(exchange, HttpStatus.UNAUTHORIZED, "Missing or invalid Authorization header");
        }

        String token = authHeader.substring(BEARER_PREFIX.length()).trim();
        if (!StringUtils.hasText(token)) {
            return apiErrorWriter.write(exchange, HttpStatus.UNAUTHORIZED, "Bearer token is empty");
        }

        try {
            Claims claims = Jwts.parser()
                    .verifyWith(signingKey)
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();

            String userId = claims.getSubject();
            String role = claims.get("role", String.class);
            if (!StringUtils.hasText(userId) || !StringUtils.hasText(role)) {
                return apiErrorWriter.write(exchange, HttpStatus.UNAUTHORIZED, "JWT token is missing required claims");
            }

            if (adminOnly && !ADMIN_ROLE.equals(role)) {
                return apiErrorWriter.write(exchange, HttpStatus.FORBIDDEN, "Admin role required");
            }

            mutatedRequest.header(HEADER_USER_ID, userId)
                    .header(HEADER_USER_ROLE, role);

            return chain.filter(exchange.mutate().request(mutatedRequest.build()).build());
        } catch (JwtException | IllegalArgumentException ex) {
            return apiErrorWriter.write(exchange, HttpStatus.UNAUTHORIZED, "Invalid or expired JWT token");
        }
    }

    @Override
    public int getOrder() {
        return -1;
    }

    private boolean requiresAuthentication(String path) {
        return path.equals("/api/v1/auth/me")
                || path.startsWith("/api/v1/bookings")
                || path.startsWith("/api/v1/payments");
    }

    private boolean requiresAdminRole(HttpMethod method, String path) {
        if (method == null || !MUTATING_METHODS.contains(method)) {
            return false;
        }
        return path.startsWith("/api/v1/movies")
                || path.startsWith("/api/v1/theaters")
                || path.startsWith("/api/v1/showtimes");
    }
}
