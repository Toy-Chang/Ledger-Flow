package com.ledgerflow.messaging.consume;

import com.ledgerflow.common.trace.TraceContext;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.client.consumer.listener.ConsumeConcurrentlyContext;
import org.apache.rocketmq.client.consumer.listener.ConsumeConcurrentlyStatus;
import org.apache.rocketmq.client.consumer.listener.MessageListenerConcurrently;
import org.apache.rocketmq.common.message.MessageExt;

/**
 * Wraps a business handler with: trace id restore, persistent idempotency, retry via RECONSUME_LATER, and a
 * business dead-letter table once retries are exhausted.
 */
@Slf4j
public class ReliableMessageListener implements MessageListenerConcurrently {
    private final String consumerGroup;
    private final MessageHandler handler;
    private final IdempotentMessageProcessor processor;
    private final DeadLetterService deadLetterService;
    private final int maxRetries;
    private final MeterRegistry meterRegistry;

    public ReliableMessageListener(String consumerGroup, MessageHandler handler, IdempotentMessageProcessor processor,
                                   DeadLetterService deadLetterService, int maxRetries, MeterRegistry meterRegistry) {
        this.consumerGroup = consumerGroup;
        this.handler = handler;
        this.processor = processor;
        this.deadLetterService = deadLetterService;
        this.maxRetries = maxRetries;
        this.meterRegistry = meterRegistry;
    }

    @Override
    public ConsumeConcurrentlyStatus consumeMessage(List<MessageExt> messages, ConsumeConcurrentlyContext context) {
        for (MessageExt message : messages) {
            if (consume(message) == ConsumeOutcome.RETRY) {
                return ConsumeConcurrentlyStatus.RECONSUME_LATER;
            }
        }
        return ConsumeConcurrentlyStatus.CONSUME_SUCCESS;
    }

    public ConsumeOutcome consume(MessageExt message) {
        String traceId = message.getUserProperty(TraceContext.MESSAGE_PROPERTY);
        TraceContext.set(traceId);
        String eventId = message.getUserProperty(MessageProperties.EVENT_ID);
        if (eventId == null || eventId.isBlank()) {
            eventId = message.getMsgId();
        }
        ConsumeOutcome outcome;
        try {
            String payload = new String(message.getBody(), StandardCharsets.UTF_8);
            boolean processed = processor.process(consumerGroup, eventId, message.getKeys(), payload, handler);
            outcome = processed ? ConsumeOutcome.PROCESSED : ConsumeOutcome.DUPLICATE;
            if (!processed) {
                log.info("Duplicate message skipped group={} eventId={} key={}", consumerGroup, eventId, message.getKeys());
            }
        } catch (RuntimeException ex) {
            outcome = onFailure(message, eventId, traceId, ex);
        } finally {
            TraceContext.clear();
        }
        meterRegistry.counter("ledgerflow.messages.consumed", "group", consumerGroup, "outcome", outcome.name()).increment();
        return outcome;
    }

    private ConsumeOutcome onFailure(MessageExt message, String eventId, String traceId, RuntimeException ex) {
        if (message.getReconsumeTimes() >= maxRetries) {
            try {
                deadLetterService.record(consumerGroup, eventId, message, traceId, ex);
                return ConsumeOutcome.DEAD_LETTERED;
            } catch (RuntimeException recordFailure) {
                // Could not persist the dead letter (e.g. database down): keep the message in the broker.
                log.error("Dead-letter write failed group={} eventId={}", consumerGroup, eventId, recordFailure);
                return ConsumeOutcome.RETRY;
            }
        }
        log.warn("Message consume failed, will retry group={} eventId={} key={} reconsumeTimes={} error={}",
                consumerGroup, eventId, message.getKeys(), message.getReconsumeTimes(), ex.toString());
        return ConsumeOutcome.RETRY;
    }
}
