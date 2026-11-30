package com.ledgerflow.messaging.consume;

public enum ConsumeOutcome {
    PROCESSED,
    DUPLICATE,
    RETRY,
    DEAD_LETTERED
}
