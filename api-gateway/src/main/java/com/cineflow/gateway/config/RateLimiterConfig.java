package com.cineflow.gateway.config;

import com.cineflow.gateway.filter.ApiErrorRequestRateLimiterGatewayFilterFactory;
import com.cineflow.gateway.filter.ApiErrorWriter;
import com.cineflow.gateway.filter.FailOpenRedisRateLimiter;
import com.cineflow.gateway.filter.JwtAuthGlobalFilter;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.ratelimit.KeyResolver;
import org.springframework.cloud.gateway.filter.ratelimit.RateLimiter;
import org.springframework.cloud.gateway.filter.ratelimit.RedisRateLimiter;
import org.springframework.cloud.gateway.support.ConfigurationService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.util.StringUtils;
import reactor.core.publisher.Mono;

import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;

@Configuration
public class RateLimiterConfig {

    @Bean
    @Primary
    public KeyResolver userOrIpKeyResolver() {
        return exchange -> {
            String userId = exchange.getRequest().getHeaders().getFirst(JwtAuthGlobalFilter.HEADER_USER_ID);
            if (StringUtils.hasText(userId)) {
                return Mono.just("user:" + userId);
            }
            InetSocketAddress remoteAddress = exchange.getRequest().getRemoteAddress();
            String ip = "unknown";
            if (remoteAddress != null) {
                ip = remoteAddress.getAddress() != null
                        ? remoteAddress.getAddress().getHostAddress()
                        : remoteAddress.getHostString();
            }
            return Mono.just("ip:" + ip);
        };
    }

    @Bean
    @Primary
    public RedisRateLimiter redisRateLimiter(
            ReactiveStringRedisTemplate redisTemplate,
            @Qualifier(RedisRateLimiter.REDIS_SCRIPT_NAME) RedisScript<List<Long>> redisScript,
            ConfigurationService configurationService,
            @Value("${rate-limit.redis-timeout:500ms}") Duration redisTimeout
    ) {
        return new FailOpenRedisRateLimiter(redisTemplate, redisScript, configurationService, redisTimeout);
    }

    @Bean
    public ApiErrorRequestRateLimiterGatewayFilterFactory apiErrorRequestRateLimiterGatewayFilterFactory(
            RateLimiter<?> rateLimiter,
            KeyResolver keyResolver,
            ApiErrorWriter apiErrorWriter
    ) {
        return new ApiErrorRequestRateLimiterGatewayFilterFactory(rateLimiter, keyResolver, apiErrorWriter);
    }
}
