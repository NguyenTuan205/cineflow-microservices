package com.cineflow.booking.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@ConfigurationProperties(prefix = "booking")
public record BookingProperties(
        Duration seatHoldDuration,
        LockProperties lock,
        CircuitBreakerProperties circuitBreaker
) {
    public BookingProperties {
        seatHoldDuration = seatHoldDuration != null ? seatHoldDuration : Duration.ofMinutes(10);
        lock = lock != null ? lock : new LockProperties(Duration.ZERO, Duration.ofSeconds(5));
        circuitBreaker = circuitBreaker != null
                ? circuitBreaker
                : new CircuitBreakerProperties(10, 50f, Duration.ofSeconds(15));
    }

    public record LockProperties(Duration waitTime, Duration leaseTime) {
        public LockProperties {
            waitTime = waitTime != null ? waitTime : Duration.ZERO;
            leaseTime = leaseTime != null ? leaseTime : Duration.ofSeconds(5);
        }
    }

    public record CircuitBreakerProperties(
            int slidingWindowSize,
            float failureRateThreshold,
            Duration waitDurationInOpenState
    ) {
        public CircuitBreakerProperties {
            slidingWindowSize = slidingWindowSize > 0 ? slidingWindowSize : 10;
            failureRateThreshold = failureRateThreshold > 0 ? failureRateThreshold : 50f;
            waitDurationInOpenState = waitDurationInOpenState != null
                    ? waitDurationInOpenState
                    : Duration.ofSeconds(15);
        }
    }
}
