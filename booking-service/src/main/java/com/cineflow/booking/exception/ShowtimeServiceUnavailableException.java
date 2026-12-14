package com.cineflow.booking.exception;

public class ShowtimeServiceUnavailableException extends RuntimeException {

    public ShowtimeServiceUnavailableException(String message) {
        super(message);
    }

    public ShowtimeServiceUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
