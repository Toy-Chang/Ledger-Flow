package com.ledgerflow.messaging.outbox;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ledgerflow.messaging.config.MessagingProperties;
import com.ledgerflow.messaging.domain.OutboxEvent;
import com.ledgerflow.messaging.domain.OutboxStatus;
import com.ledgerflow.messaging.mapper.OutboxEventMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

class OutboxRelayTest {
    private OutboxEventMapper mapper;
    private MessagePublisher publisher;
    private OutboxRelay relay;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        mapper = mock(OutboxEventMapper.class);
        publisher = mock(MessagePublisher.class);
        TransactionTemplate tx = mock(TransactionTemplate.class);
        when(tx.execute(any())).thenAnswer(inv -> ((TransactionCallback<Object>) inv.getArgument(0)).doInTransaction(null));
        var properties = new MessagingProperties(
                new MessagingProperties.RocketMq(false, "x:9876", "g", 1000),
                new MessagingProperties.Outbox(true, 200, 50, 3, 60),
                new MessagingProperties.Consumer(3, 1, 1));
        relay = new OutboxRelay(mapper, publisher, tx, properties, new SimpleMeterRegistry());
    }

    @Test
    void marksSentAfterBrokerConfirms() throws Exception {
        OutboxEvent e1 = event(0);
        OutboxEvent e2 = event(0);
        when(mapper.lockDueEvents(any(LocalDateTime.class), anyInt())).thenReturn(List.of(e1, e2));

        OutboxRelay.BatchResult result = relay.relayOnce();

        assertEquals(2, result.sent());
        assertEquals(OutboxStatus.SENT, e1.getStatus());
        assertEquals(OutboxStatus.SENT, e2.getStatus());
        verify(publisher, times(2)).publish(any());
    }

    @Test
    void failureSchedulesRetryAndStopsBatch() throws Exception {
        OutboxEvent e1 = event(0);
        OutboxEvent e2 = event(0);
        when(mapper.lockDueEvents(any(LocalDateTime.class), anyInt())).thenReturn(List.of(e1, e2));
        org.mockito.Mockito.doThrow(new IllegalStateException("broker down")).when(publisher).publish(e1);

        OutboxRelay.BatchResult result = relay.relayOnce();

        assertEquals(1, result.failed());
        assertEquals(OutboxStatus.NEW, e1.getStatus());
        assertEquals(1, e1.getAttempts());
        verify(publisher, never()).publish(e2);
        verify(mapper).updateById(e1);
    }

    @Test
    void exhaustedAttemptsMarkFailed() throws Exception {
        OutboxEvent e1 = event(2);
        when(mapper.lockDueEvents(any(LocalDateTime.class), anyInt())).thenReturn(List.of(e1));
        org.mockito.Mockito.doThrow(new IllegalStateException("broker down")).when(publisher).publish(e1);

        relay.relayOnce();

        assertEquals(OutboxStatus.FAILED, e1.getStatus());
        assertEquals(3, e1.getAttempts());
    }

    @Test
    void backoffDoublesAndCaps() {
        assertEquals(1, relay.backoffSeconds(1));
        assertEquals(2, relay.backoffSeconds(2));
        assertEquals(8, relay.backoffSeconds(4));
        assertEquals(60, relay.backoffSeconds(30));
    }

    private OutboxEvent event(int attempts) {
        OutboxEvent e = new OutboxEvent();
        e.setEventId(java.util.UUID.randomUUID().toString());
        e.setTopic("t");
        e.setMessageKey("k");
        e.setPayload("{}");
        e.setStatus(OutboxStatus.NEW);
        e.setAttempts(attempts);
        return e;
    }
}
