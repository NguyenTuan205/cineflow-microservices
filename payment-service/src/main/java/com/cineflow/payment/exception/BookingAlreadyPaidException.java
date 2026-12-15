package com.cineflow.payment.exception;

public class BookingAlreadyPaidException extends RuntimeException {

    public BookingAlreadyPaidException(String message) {
        super(message);
    }
}
