package com.cineflow.booking.exception;

public class BookingRateLimitExceededException extends RuntimeException {

    public BookingRateLimitExceededException(String message) {
        super(message);
    }
}
