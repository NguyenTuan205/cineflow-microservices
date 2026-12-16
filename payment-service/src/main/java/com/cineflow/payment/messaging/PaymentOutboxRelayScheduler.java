package com.cineflow.payment.messaging;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "payment.outbox.relay.enabled", havingValue = "true", matchIfMissing = true)
@RequiredArgsConstructor
public class PaymentOutboxRelayScheduler {

    private final PaymentOutboxRelayService paymentOutboxRelayService;

    @Scheduled(fixedDelayString = "${payment.outbox.relay.poll-interval:1s}")
    public void runOutboxRelay() {
        paymentOutboxRelayService.relayPendingEvents();
    }
}
