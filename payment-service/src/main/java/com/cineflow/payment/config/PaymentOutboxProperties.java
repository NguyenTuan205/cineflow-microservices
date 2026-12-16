package com.cineflow.payment.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@Getter
@Setter
@ConfigurationProperties(prefix = "payment.outbox.relay")
public class PaymentOutboxProperties {

    private boolean enabled = true;
    private Duration pollInterval = Duration.ofSeconds(1);
    private int batchSize = 50;
    private Duration sendTimeout = Duration.ofSeconds(5);
}
