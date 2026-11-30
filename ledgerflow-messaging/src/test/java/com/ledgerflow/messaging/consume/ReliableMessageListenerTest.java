package com.ledgerflow.messaging.consume;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.charset.StandardCharsets;
import org.apache.rocketmq.common.message.MessageExt;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ReliableMessageListenerTest {
    private IdempotentMessageProcessor processor;
    private DeadLetterService deadLetters;
    private ReliableMessageListener listener;

    @BeforeEach
    void setUp() {
        processor = mock(IdempotentMessageProcessor.class);
        deadLetters = mock(DeadLetterService.class);
        listener = new ReliableMessageListener("g", payload -> { }, processor, deadLetters, 3, new SimpleMeterRegistry());
    }

    @Test
    void processedAndDuplicateAreAcknowledged() {
        when(processor.process(eq("g"), eq("e1"), any(), anyString(), any())).thenReturn(true);
        when(processor.process(eq("g"), eq("e2"), any(), anyString(), any())).thenReturn(false);

        assertEquals(ConsumeOutcome.PROCESSED, listener.consume(message("e1", 0)));
        assertEquals(ConsumeOutcome.DUPLICATE, listener.consume(message("e2", 0)));
    }

    @Test
    void failureBelowLimitIsRetried() {
        when(processor.process(any(), any(), any(), any(), any())).thenThrow(new IllegalStateException("db"));

        assertEquals(ConsumeOutcome.RETRY, listener.consume(message("e1", 2)));
        verify(deadLetters, never()).record(any(), any(), any(), any(), any());
    }

    @Test
    void failureAtLimitIsDeadLettered() {
        when(processor.process(any(), any(), any(), any(), any())).thenThrow(new IllegalStateException("db"));

        assertEquals(ConsumeOutcome.DEAD_LETTERED, listener.consume(message("e1", 3)));
        verify(deadLetters).record(eq("g"), eq("e1"), any(), any(), any());
    }

    private MessageExt message(String eventId, int reconsumeTimes) {
        MessageExt m = new MessageExt();
        m.setTopic("t");
        m.setKeys("TF1");
        m.setBody("{}".getBytes(StandardCharsets.UTF_8));
        m.putUserProperty(MessageProperties.EVENT_ID, eventId);
        m.setReconsumeTimes(reconsumeTimes);
        return m;
    }
}
