package com.cineflow.booking.config;

import com.cineflow.booking.exception.InvalidBookingRequestException;
import com.cineflow.booking.exception.ResourceNotFoundException;
import com.cineflow.booking.exception.SeatUnavailableException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class ResilienceConfig {

    public static final String SHOWTIME_HOLD_CIRCUIT_BREAKER = "showtimeHold";

    @Bean
    @ConditionalOnMissingBean
    public CircuitBreakerRegistry circuitBreakerRegistry() {
        return CircuitBreakerRegistry.ofDefaults();
    }

    @Bean
    public CircuitBreaker showtimeHoldCircuitBreaker(
            CircuitBreakerRegistry circuitBreakerRegistry,
            BookingProperties bookingProperties
    ) {
        BookingProperties.CircuitBreakerProperties props = bookingProperties.circuitBreaker();
        CircuitBreakerConfig config = CircuitBreakerConfig.custom()
                .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                .slidingWindowSize(props.slidingWindowSize())
                .minimumNumberOfCalls(props.slidingWindowSize())
                .failureRateThreshold(props.failureRateThreshold())
                .waitDurationInOpenState(props.waitDurationInOpenState())
                .ignoreExceptions(
                        InvalidBookingRequestException.class,
                        ResourceNotFoundException.class,
                        SeatUnavailableException.class
                )
                .build();
        return circuitBreakerRegistry.circuitBreaker(SHOWTIME_HOLD_CIRCUIT_BREAKER, config);
    }
}
