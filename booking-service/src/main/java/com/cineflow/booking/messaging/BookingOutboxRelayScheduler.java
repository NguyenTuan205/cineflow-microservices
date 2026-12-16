package com.cineflow.booking.messaging;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "booking.outbox.relay.enabled", havingValue = "true", matchIfMissing = true)
@RequiredArgsConstructor
public class BookingOutboxRelayScheduler {

    private final BookingOutboxRelayService bookingOutboxRelayService;

    @Scheduled(fixedDelayString = "${booking.outbox.relay.poll-interval:1s}")
    public void runOutboxRelay() {
        bookingOutboxRelayService.relayPendingEvents();
    }
}
