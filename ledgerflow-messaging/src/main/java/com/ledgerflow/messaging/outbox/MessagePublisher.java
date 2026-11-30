package com.ledgerflow.messaging.outbox;

import com.ledgerflow.messaging.domain.OutboxEvent;

/** Sends one stored event to the broker. Must throw unless the broker confirmed the message. */
public interface MessagePublisher {
    void publish(OutboxEvent event) throws Exception;
}
