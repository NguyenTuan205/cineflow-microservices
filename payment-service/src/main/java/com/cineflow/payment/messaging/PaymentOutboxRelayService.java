package com.cineflow.payment.messaging;

import com.cineflow.common.event.SagaTopics;
import com.cineflow.payment.config.PaymentOutboxProperties;
import com.cineflow.payment.entity.OutboxEvent;
import com.cineflow.payment.entity.OutboxStatus;
import com.cineflow.payment.repository.OutboxEventRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
public class PaymentOutboxRelayService {

    private final OutboxEventRepository outboxEventRepository;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;
    private final PaymentOutboxProperties properties;
    private final OutboxTraceContextSupport outboxTraceContextSupport;

    @Transactional
    public int relayPendingEvents() {
        List<OutboxEvent> pending = outboxEventRepository.findPendingForUpdate(properties.getBatchSize());
        if (pending.isEmpty()) {
            return 0;
        }

        int published = 0;
        long timeoutMs = properties.getSendTimeout().toMillis();

        for (OutboxEvent event : pending) {
            try {
                String topic = SagaTopics.resolveTopic(event.getEventType());
                String partitionKey = resolvePartitionKey(event);
                outboxTraceContextSupport.runWithTraceparent(
                        event.getTraceparent(),
                        "payment.outbox.relay",
                        () -> kafkaTemplate.send(topic, partitionKey, event.getPayload())
                                .get(timeoutMs, TimeUnit.MILLISECONDS)
                );
                event.setStatus(OutboxStatus.SENT);
                published++;
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                log.error("Interrupted while publishing payment outbox event id={}", event.getId(), ex);
                break;
            } catch (Exception ex) {
                log.error("Failed to publish payment outbox event id={} type={}; will retry on next poll",
                        event.getId(), event.getEventType(), ex);
            }
        }

        return published;
    }

    private String resolvePartitionKey(OutboxEvent event) {
        try {
            JsonNode root = objectMapper.readTree(event.getPayload());
            String bookingId = root.path("bookingId").asText(null);
            if (bookingId != null && !bookingId.isBlank()) {
                return bookingId;
            }
        } catch (Exception ex) {
            log.warn("Could not extract bookingId from payment outbox event id={}, falling back to aggregateId",
                    event.getId(), ex);
        }
        return event.getAggregateId();
    }
}
