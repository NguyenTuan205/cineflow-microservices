package com.cineflow.booking.service.client;

import com.cineflow.booking.dto.HoldSeatsRequest;
import com.cineflow.booking.dto.HoldSeatsResponse;
import com.cineflow.booking.exception.ShowtimeServiceUnavailableException;
import feign.FeignException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class ShowtimeHoldClient {

    private final ShowtimeFeignClient showtimeFeignClient;
    private final CircuitBreaker showtimeHoldCircuitBreaker;

    public HoldSeatsResponse holdSeats(Long showtimeId, HoldSeatsRequest request) {
        try {
            return showtimeHoldCircuitBreaker.executeSupplier(() -> invokeHoldSeats(showtimeId, request));
        } catch (CallNotPermittedException ex) {
            throw new ShowtimeServiceUnavailableException(
                    "Showtime service is temporarily unavailable. Please try again later.",
                    ex
            );
        }
    }

    private HoldSeatsResponse invokeHoldSeats(Long showtimeId, HoldSeatsRequest request) {
        try {
            return showtimeFeignClient.holdSeats(showtimeId, request);
        } catch (FeignException ex) {
            throw new ShowtimeServiceUnavailableException(
                    "Failed to communicate with Showtime service.",
                    ex
            );
        }
    }
}
