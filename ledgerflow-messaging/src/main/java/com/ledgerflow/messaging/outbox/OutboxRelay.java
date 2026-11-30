package com.ledgerflow.messaging.outbox;

import com.ledgerflow.messaging.config.MessagingProperties;
import com.ledgerflow.messaging.domain.OutboxEvent;
import com.ledgerflow.messaging.domain.OutboxStatus;
import com.ledgerflow.messaging.mapper.OutboxEventMapper;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Polls {@code outbox_events} and sends due events. At-least-once: an event stays NEW until the broker confirmed
 * it, so a crash between "sent" and "marked SENT" causes a resend, never a loss.
 */
@Slf4j
@Component
public class OutboxRelay {
    private static final int MAX_ERROR_LENGTH = 500;

    private final OutboxEventMapper mapper;
    private final MessagePublisher publisher;
    private final TransactionTemplate transactionTemplate;
    private final MessagingProperties.Outbox config;
    private final AtomicLong pending = new AtomicLong();
    private final Counter published;
    private final Counter failures;
    private final Counter exhausted;

    public OutboxRelay(OutboxEventMapper mapper, MessagePublisher publisher, TransactionTemplate transactionTemplate,
                       MessagingProperties properties, MeterRegistry meterRegistry) {
        this.mapper = mapper;
        this.publisher = publisher;
        this.transactionTemplate = transactionTemplate;
        this.config = properties.outbox();
        this.published = meterRegistry.counter("ledgerflow.outbox.published");
        this.failures = meterRegistry.counter("ledgerflow.outbox.publish.failures");
        this.exhausted = meterRegistry.counter("ledgerflow.outbox.exhausted");
        Gauge.builder("ledgerflow.outbox.pending", pending, AtomicLong::get)
                .description("outbox events waiting to be sent").register(meterRegistry);
    }

    @Scheduled(fixedDelayString = "${ledgerflow.messaging.outbox.poll-interval-ms:200}")
    public void scheduledRelay() {
        if (!config.relayEnabled()) {
            return;
        }
        try {
            BatchResult result;
            do {
                result = relayOnce();
            } while (result.claimed() == config.batchSize() && result.failed() == 0);
            pending.set(mapper.countPending());
        } catch (RuntimeException ex) {
            log.warn("Outbox relay cycle failed: {}", ex.getMessage());
        }
    }

    /**
     * One claim-send-mark cycle in one short transaction. The batch stops at the first send failure so a broker
     * outage does not hold row locks for batchSize x sendTimeout.
     */
    public BatchResult relayOnce() {
        BatchResult result = transactionTemplate.execute(status -> {
            List<OutboxEvent> due = mapper.lockDueEvents(LocalDateTime.now(), config.batchSize());
            int sent = 0;
            int failed = 0;
            for (OutboxEvent event : due) {
                try {
                    publisher.publish(event);
                    event.setStatus(OutboxStatus.SENT);
                    event.setSentAt(LocalDateTime.now());
                    event.setAttempts(event.getAttempts() + 1);
                    event.setLastError(null);
                    mapper.updateById(event);
                    sent++;
                } catch (Exception ex) {
                    recordFailure(event, ex);
                    failed++;
                    break;
                }
            }
            return new BatchResult(due.size(), sent, failed);
        });
        published.increment(result.sent());
        return result;
    }

    private void recordFailure(OutboxEvent event, Exception ex) {
        int attempts = event.getAttempts() + 1;
        event.setAttempts(attempts);
        event.setLastError(truncate(ex.getClass().getSimpleName() + ": " + ex.getMessage()));
        failures.increment();
        if (attempts >= config.maxAttempts()) {
            event.setStatus(OutboxStatus.FAILED);
            exhausted.increment();
            log.error("Outbox event exhausted retries eventId={} topic={} key={}", event.getEventId(),
                    event.getTopic(), event.getMessageKey());
        } else {
            event.setNextAttemptAt(LocalDateTime.now().plusSeconds(backoffSeconds(attempts)));
            log.warn("Outbox publish failed eventId={} attempt={} error={}", event.getEventId(), attempts, ex.getMessage());
        }
        mapper.updateById(event);
    }

    /** 1, 2, 4, 8 ... seconds, capped at maxBackoffSeconds. */
    public long backoffSeconds(int attempts) {
        long delay = 1L << Math.min(Math.max(attempts, 1) - 1, 20);
        return Math.min(delay, config.maxBackoffSeconds());
    }

    private static String truncate(String text) {
        return text == null || text.length() <= MAX_ERROR_LENGTH ? text : text.substring(0, MAX_ERROR_LENGTH);
    }

    public record BatchResult(int claimed, int sent, int failed) {
    }
}
