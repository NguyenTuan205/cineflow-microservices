package com.cineflow.booking.config;

import com.cineflow.booking.exception.InvalidBookingRequestException;
import com.cineflow.booking.exception.ResourceNotFoundException;
import com.cineflow.booking.exception.SeatUnavailableException;
import com.cineflow.booking.exception.ShowtimeServiceUnavailableException;
import com.cineflow.common.error.ApiError;
import com.fasterxml.jackson.databind.ObjectMapper;
import feign.Response;
import feign.Retryer;
import feign.codec.ErrorDecoder;
import org.springframework.context.annotation.Bean;

import java.io.IOException;
import java.io.InputStream;

public class ShowtimeFeignConfig {

    @Bean
    public Retryer showtimeRetryer() {
        return Retryer.NEVER_RETRY;
    }

    @Bean
    public ErrorDecoder showtimeErrorDecoder(ObjectMapper objectMapper) {
        return (methodKey, response) -> {
            String message = extractMessage(response, objectMapper);
            return switch (response.status()) {
                case 400 -> new InvalidBookingRequestException(message);
                case 404 -> new ResourceNotFoundException(message);
                case 409 -> new SeatUnavailableException(message);
                default -> new ShowtimeServiceUnavailableException(message);
            };
        };
    }

    private String extractMessage(Response response, ObjectMapper objectMapper) {
        if (response.body() != null) {
            try (InputStream bodyStream = response.body().asInputStream()) {
                ApiError apiError = objectMapper.readValue(bodyStream, ApiError.class);
                if (apiError != null && apiError.message() != null && !apiError.message().isBlank()) {
                    return apiError.message();
                }
            } catch (IOException ignored) {
                // Fall back to status-based message when response body is not an ApiError JSON payload
            }
        }
        return "Showtime service returned status " + response.status();
    }
}
