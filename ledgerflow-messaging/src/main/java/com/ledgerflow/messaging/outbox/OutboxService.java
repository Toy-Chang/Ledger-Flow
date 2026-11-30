package com.ledgerflow.messaging.outbox;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ledgerflow.common.trace.TraceContext;
import com.ledgerflow.messaging.domain.OutboxEvent;
import com.ledgerflow.messaging.domain.OutboxStatus;
import com.ledgerflow.messaging.mapper.OutboxEventMapper;
import java.time.LocalDateTime;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class OutboxService {
    private final OutboxEventMapper outboxEventMapper;
    private final ObjectMapper objectMapper;

    /**
     * Stores an event in the caller's transaction. MANDATORY makes it impossible to write an event that is not
     * atomically tied to the business change it announces.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public OutboxEvent enqueue(String eventId, String topic, String tag, String messageKey, String aggregateId,
                               String eventType, Object payload) {
        OutboxEvent event = new OutboxEvent();
        event.setEventId(eventId);
        event.setTopic(topic);
        event.setTag(tag);
        event.setMessageKey(messageKey);
        event.setAggregateId(aggregateId);
        event.setEventType(eventType);
        event.setPayload(toJson(payload));
        event.setTraceId(TraceContext.get());
        event.setStatus(OutboxStatus.NEW);
        event.setAttempts(0);
        LocalDateTime now = LocalDateTime.now();
        event.setNextAttemptAt(now);
        event.setCreatedAt(now);
        outboxEventMapper.insert(event);
        return event;
    }

    private String toJson(Object payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException ex) {
            throw new IllegalArgumentException("event payload is not serializable", ex);
        }
    }
}
