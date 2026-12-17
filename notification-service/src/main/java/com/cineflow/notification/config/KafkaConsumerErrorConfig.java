package com.cineflow.notification.config;

import com.cineflow.common.event.NonRetryableEventException;
import com.cineflow.common.event.SagaTopics;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.common.TopicPartition;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.ExponentialBackOffWithMaxRetries;

import java.time.Duration;

@Slf4j
@Configuration
public class KafkaConsumerErrorConfig {

    @Bean
    public CommonErrorHandler kafkaErrorHandler(
            KafkaTemplate<String, String> kafkaTemplate,
            @Value("${spring.kafka.consumer.group-id}") String groupId,
            @Value("${notification.kafka.retry.max-retries:3}") int maxRetries,
            @Value("${notification.kafka.retry.initial-interval:1s}") Duration initialInterval,
            @Value("${notification.kafka.retry.multiplier:2.0}") double multiplier,
            @Value("${notification.kafka.retry.max-interval:10s}") Duration maxInterval
    ) {
        DeadLetterPublishingRecoverer recoverer = new DeadLetterPublishingRecoverer(
                kafkaTemplate,
                (record, ex) -> {
                    String dltTopic = SagaTopics.dltTopic(record.topic(), groupId);
                    log.error(
                            "Routing failed Kafka record to DLT topic={} originalTopic={} partition={} offset={} key={}",
                            dltTopic, record.topic(), record.partition(), record.offset(), record.key(), ex
                    );
                    return new TopicPartition(dltTopic, -1);
                }
        );

        ExponentialBackOffWithMaxRetries backOff = new ExponentialBackOffWithMaxRetries(maxRetries);
        backOff.setInitialInterval(initialInterval.toMillis());
        backOff.setMultiplier(multiplier);
        backOff.setMaxInterval(maxInterval.toMillis());

        DefaultErrorHandler errorHandler = new DefaultErrorHandler(recoverer, backOff);
        errorHandler.addNotRetryableExceptions(NonRetryableEventException.class);
        errorHandler.setRetryListeners((record, ex, deliveryAttempt) -> log.warn(
                "Kafka consumer retry attempt={} topic={} partition={} offset={} key={} error={}",
                deliveryAttempt, record.topic(), record.partition(), record.offset(), record.key(), ex.getMessage()
        ));
        return errorHandler;
    }
}
