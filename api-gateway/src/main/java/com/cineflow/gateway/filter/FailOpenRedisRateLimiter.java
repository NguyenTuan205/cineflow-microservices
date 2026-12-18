package com.cineflow.gateway.filter;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.filter.ratelimit.RedisRateLimiter;
import org.springframework.cloud.gateway.support.ConfigurationService;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * Redis-backed token-bucket rate limiter that fails open with a bounded timeout
 * when Redis is unavailable or unresponsive (ADR-0007).
 */
public class FailOpenRedisRateLimiter extends RedisRateLimiter {

    private static final Logger log = LoggerFactory.getLogger(FailOpenRedisRateLimiter.class);

    private final Duration redisTimeout;

    public FailOpenRedisRateLimiter(
            ReactiveStringRedisTemplate redisTemplate,
            RedisScript<List<Long>> script,
            ConfigurationService configurationService,
            Duration redisTimeout
    ) {
        super(redisTemplate, script, configurationService);
        this.redisTimeout = redisTimeout;
    }

    @Override
    public Mono<Response> isAllowed(String routeId, String id) {
        return super.isAllowed(routeId, id)
                .timeout(redisTimeout)
                .map(response -> {
                    if ("-1".equals(response.getHeaders().get(REMAINING_HEADER))) {
                        log.warn("Redis rate limiter unavailable for route={} key={}; failing open", routeId, id);
                        return new Response(true, Map.of());
                    }
                    return response;
                })
                .onErrorResume(ex -> {
                    log.warn("Redis rate limiter unavailable for route={} key={}; failing open: {}",
                            routeId, id, ex.getMessage());
                    return Mono.just(new Response(true, Map.of()));
                });
    }
}
