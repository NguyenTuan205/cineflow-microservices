package com.cineflow.booking.messaging;

import com.cineflow.booking.service.BookingExpiryService;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "booking.expiry.enabled", havingValue = "true", matchIfMissing = true)
@RequiredArgsConstructor
public class BookingExpiryScheduler {

    private final BookingExpiryService bookingExpiryService;

    @Scheduled(fixedDelayString = "${booking.expiry.poll-interval:30s}")
    public void runExpirySweep() {
        bookingExpiryService.expireOverdueBookings();
    }
}
