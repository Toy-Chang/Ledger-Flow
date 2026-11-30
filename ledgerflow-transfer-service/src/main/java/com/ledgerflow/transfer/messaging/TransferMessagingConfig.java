package com.ledgerflow.transfer.messaging;

import com.ledgerflow.common.event.MessageTopics;
import com.ledgerflow.messaging.config.MessagingProperties;
import com.ledgerflow.messaging.consume.DeadLetterService;
import com.ledgerflow.messaging.consume.IdempotentMessageProcessor;
import com.ledgerflow.messaging.consume.ManagedPushConsumer;
import com.ledgerflow.messaging.consume.ReliableMessageListener;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class TransferMessagingConfig {
    @Bean
    public ReliableMessageListener transferResultListener(TransferResultHandler handler, IdempotentMessageProcessor processor,
                                                          DeadLetterService deadLetterService, MessagingProperties properties,
                                                          MeterRegistry meterRegistry) {
        return new ReliableMessageListener(TransferResultHandler.CONSUMER_GROUP, handler, processor, deadLetterService,
                properties.consumer().maxRetries(), meterRegistry);
    }

    @Bean
    @ConditionalOnProperty(prefix = "ledgerflow.messaging.rocketmq", name = "enabled", havingValue = "true", matchIfMissing = true)
    public ManagedPushConsumer transferResultConsumer(ReliableMessageListener transferResultListener,
                                                      MessagingProperties properties) {
        return new ManagedPushConsumer(TransferResultHandler.CONSUMER_GROUP, MessageTopics.TRANSFER_RESULT,
                MessageTopics.TAG_TRANSFER_POSTED + " || " + MessageTopics.TAG_TRANSFER_REJECTED,
                transferResultListener, properties);
    }
}
