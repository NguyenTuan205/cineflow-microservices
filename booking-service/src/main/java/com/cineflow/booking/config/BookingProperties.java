package com.cineflow.booking.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@ConfigurationProperties(prefix = "booking")
public record BookingProperties(
        Duration seatHoldDuration,
        LockProperties lock,
        CircuitBreakerProperties circuitBreaker,
        ExpiryProperties expiry,
        AntiHoardingProperties antiHoarding,
        OutboxProperties outbox
) {
    public BookingProperties {
        seatHoldDuration = seatHoldDuration != null ? seatHoldDuration : Duration.ofMinutes(10);
        lock = lock != null ? lock : new LockProperties(Duration.ZERO, Duration.ofSeconds(5));
        circuitBreaker = circuitBreaker != null
                ? circuitBreaker
                : new CircuitBreakerProperties(10, 50f, Duration.ofSeconds(15));
        expiry = expiry != null ? expiry : new ExpiryProperties(true, Duration.ofSeconds(30), 50);
        antiHoarding = antiHoarding != null ? antiHoarding : new AntiHoardingProperties(Duration.ofMinutes(5), 3);
        outbox = outbox != null ? outbox : new OutboxProperties(null);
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

    public record ExpiryProperties(Boolean enabled, Duration pollInterval, int batchSize) {
        public ExpiryProperties {
            enabled = enabled != null ? enabled : true;
            pollInterval = pollInterval != null ? pollInterval : Duration.ofSeconds(30);
            batchSize = batchSize > 0 ? batchSize : 50;
        }
    }

    public record AntiHoardingProperties(Duration cooldownDuration, int maxExpiredPerShowtime) {
        public AntiHoardingProperties {
            cooldownDuration = cooldownDuration != null ? cooldownDuration : Duration.ofMinutes(5);
            maxExpiredPerShowtime = maxExpiredPerShowtime > 0 ? maxExpiredPerShowtime : 3;
        }
    }

    public record OutboxProperties(OutboxRelayProperties relay) {
        public OutboxProperties {
            relay = relay != null
                    ? relay
                    : new OutboxRelayProperties(true, Duration.ofSeconds(1), 50, Duration.ofSeconds(5));
        }
    }

    public record OutboxRelayProperties(
            Boolean enabled,
            Duration pollInterval,
            int batchSize,
            Duration sendTimeout
    ) {
        public OutboxRelayProperties {
            enabled = enabled != null ? enabled : true;
            pollInterval = pollInterval != null ? pollInterval : Duration.ofSeconds(1);
            batchSize = batchSize > 0 ? batchSize : 50;
            sendTimeout = sendTimeout != null ? sendTimeout : Duration.ofSeconds(5);
        }
    }
}
