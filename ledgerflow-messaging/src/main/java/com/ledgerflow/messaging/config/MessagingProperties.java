package com.ledgerflow.messaging.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties(prefix = "ledgerflow.messaging")
public record MessagingProperties(
        @DefaultValue RocketMq rocketmq,
        @DefaultValue Outbox outbox,
        @DefaultValue Consumer consumer
) {
    /**
     * @param enabled false disables the RocketMQ producer and all consumers (used by Testcontainers tests,
     *                which supply their own {@code MessagePublisher})
     */
    public record RocketMq(
            @DefaultValue("true") boolean enabled,
            @DefaultValue("localhost:9876") String nameServer,
            @DefaultValue("ledgerflow-producer") String producerGroup,
            @DefaultValue("3000") int sendTimeoutMs
    ) {
    }

    public record Outbox(
            @DefaultValue("true") boolean relayEnabled,
            @DefaultValue("200") long pollIntervalMs,
            @DefaultValue("50") int batchSize,
            @DefaultValue("10") int maxAttempts,
            @DefaultValue("60") long maxBackoffSeconds
    ) {
    }

    /**
     * @param maxRetries a message whose reconsume count reaches this value and still fails is written to the
     *                   business dead-letter table and acknowledged
     */
    public record Consumer(
            @DefaultValue("3") int maxRetries,
            @DefaultValue("4") int threadsMin,
            @DefaultValue("8") int threadsMax
    ) {
    }
}
