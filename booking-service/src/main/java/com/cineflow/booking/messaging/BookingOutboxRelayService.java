package com.cineflow.booking.messaging;

import com.cineflow.booking.config.BookingProperties;
import com.cineflow.booking.entity.OutboxEvent;
import com.cineflow.booking.entity.OutboxStatus;
import com.cineflow.booking.repository.OutboxEventRepository;
import com.cineflow.common.event.SagaTopics;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.concurrent.TimeUnit;

@Slf4j
@Service
@RequiredArgsConstructor
public class BookingOutboxRelayService {

    private final OutboxEventRepository outboxEventRepository;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final BookingProperties bookingProperties;
    private final OutboxTraceContextSupport outboxTraceContextSupport;

    @Transactional
    public int relayPendingEvents() {
        BookingProperties.OutboxRelayProperties relay = bookingProperties.outbox().relay();
        List<OutboxEvent> pending = outboxEventRepository.findPendingForUpdate(relay.batchSize());
        if (pending.isEmpty()) {
            return 0;
        }

        int published = 0;
        long timeoutMs = relay.sendTimeout().toMillis();

        for (OutboxEvent event : pending) {
            try {
                String topic = SagaTopics.resolveTopic(event.getEventType());
                String partitionKey = event.getAggregateId();
                outboxTraceContextSupport.runWithTraceparent(
                        event.getTraceparent(),
                        "booking.outbox.relay",
                        () -> kafkaTemplate.send(topic, partitionKey, event.getPayload())
                                .get(timeoutMs, TimeUnit.MILLISECONDS)
                );
                event.setStatus(OutboxStatus.SENT);
                published++;
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                log.error("Interrupted while publishing booking outbox event id={}", event.getId(), ex);
                break;
            } catch (Exception ex) {
                log.error("Failed to publish booking outbox event id={} type={}; will retry on next poll",
                        event.getId(), event.getEventType(), ex);
            }
        }

        return published;
    }
}
