package com.ledgerflow.messaging.consume;

/**
 * Business handling of one message. Runs inside the transaction that also writes the consume log, so the
 * business change and the "consumed" mark commit together or not at all.
 */
@FunctionalInterface
public interface MessageHandler {
    void handle(String payload) throws Exception;
}
