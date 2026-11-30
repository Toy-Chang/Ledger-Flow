package com.ledgerflow.messaging.consume;

import com.ledgerflow.messaging.domain.ConsumeLog;
import com.ledgerflow.messaging.mapper.ConsumeLogMapper;
import java.time.LocalDateTime;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
@RequiredArgsConstructor
public class IdempotentMessageProcessor {
    private final ConsumeLogMapper consumeLogMapper;
    private final TransactionTemplate transactionTemplate;

    /**
     * Inserts the consume log row first, then runs the handler, all in one transaction. A concurrent duplicate
     * blocks on the unique key until the first commits, then sees the duplicate and skips.
     *
     * @return true if the handler ran and committed, false if the event was already consumed by this group
     */
    public boolean process(String consumerGroup, String eventId, String messageKey, String payload, MessageHandler handler) {
        Boolean processed = transactionTemplate.execute(status -> {
            ConsumeLog entry = new ConsumeLog();
            entry.setConsumerGroup(consumerGroup);
            entry.setEventId(eventId);
            entry.setMessageKey(messageKey);
            entry.setConsumedAt(LocalDateTime.now());
            try {
                consumeLogMapper.insert(entry);
            } catch (DuplicateKeyException duplicate) {
                return false;
            }
            try {
                handler.handle(payload);
            } catch (RuntimeException ex) {
                throw ex;
            } catch (Exception ex) {
                throw new MessageHandlingException(ex);
            }
            return true;
        });
        return Boolean.TRUE.equals(processed);
    }

    public static class MessageHandlingException extends RuntimeException {
        public MessageHandlingException(Throwable cause) {
            super(cause);
        }
    }
}
