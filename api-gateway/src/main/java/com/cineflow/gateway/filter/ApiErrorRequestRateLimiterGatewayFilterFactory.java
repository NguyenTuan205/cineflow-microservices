package com.cineflow.gateway.filter;

import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.cloud.gateway.filter.factory.RequestRateLimiterGatewayFilterFactory;
import org.springframework.cloud.gateway.filter.ratelimit.KeyResolver;
import org.springframework.cloud.gateway.filter.ratelimit.RateLimiter;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils;
import org.springframework.http.HttpStatus;
import reactor.core.publisher.Mono;

import java.util.Map;

/**
 * Customizes Spring Cloud Gateway's RequestRateLimiter filter so rejected requests
 * return the standard CineFlow ApiError JSON body while preserving X-RateLimit-* headers.
 */
public class ApiErrorRequestRateLimiterGatewayFilterFactory extends RequestRateLimiterGatewayFilterFactory {

    private static final String RATE_LIMIT_EXCEEDED_MESSAGE = "Rate limit exceeded. Please try again later.";
    private static final String EMPTY_KEY_MESSAGE = "Rate limit key could not be resolved";

    private final ApiErrorWriter apiErrorWriter;

    public ApiErrorRequestRateLimiterGatewayFilterFactory(
            RateLimiter<?> defaultRateLimiter,
            KeyResolver defaultKeyResolver,
            ApiErrorWriter apiErrorWriter
    ) {
        super(defaultRateLimiter, defaultKeyResolver);
        this.apiErrorWriter = apiErrorWriter;
    }

    @Override
    public String name() {
        return "CineFlowRateLimiter";
    }

    @Override
    public GatewayFilter apply(Config config) {
        KeyResolver resolver = config.getKeyResolver() != null ? config.getKeyResolver() : getDefaultKeyResolver();
        RateLimiter<?> limiter = config.getRateLimiter() != null ? config.getRateLimiter() : getDefaultRateLimiter();
        boolean denyEmpty = config.getDenyEmptyKey() != null ? config.getDenyEmptyKey() : isDenyEmptyKey();
        HttpStatus statusCode = config.getStatusCode() != null ? config.getStatusCode() : HttpStatus.TOO_MANY_REQUESTS;

        return (exchange, chain) -> resolver.resolve(exchange)
                .defaultIfEmpty("")
                .flatMap(key -> {
                    if (key.isEmpty()) {
                        if (denyEmpty) {
                            return apiErrorWriter.write(exchange, HttpStatus.FORBIDDEN, EMPTY_KEY_MESSAGE);
                        }
                        return chain.filter(exchange);
                    }

                    String routeId = config.getRouteId();
                    if (routeId == null) {
                        Route route = exchange.getAttribute(ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR);
                        routeId = route != null ? route.getId() : "default";
                    }

                    return limiter.isAllowed(routeId, key).flatMap(response -> {
                        for (Map.Entry<String, String> header : response.getHeaders().entrySet()) {
                            exchange.getResponse().getHeaders().add(header.getKey(), header.getValue());
                        }
                        if (response.isAllowed()) {
                            return chain.filter(exchange);
                        }
                        return apiErrorWriter.write(exchange, statusCode, RATE_LIMIT_EXCEEDED_MESSAGE);
                    });
                });
    }
}
