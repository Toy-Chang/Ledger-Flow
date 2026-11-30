package com.ledgerflow.common.event;

import java.time.Instant;

/**
 * @param result {@code POSTED} or {@code REJECTED}
 */
public record TransferResultEvent(
        String eventId,
        String transferNo,
        String result,
        String rejectCode,
        String rejectReason,
        Instant occurredAt
) {
    public static final String POSTED = "POSTED";
    public static final String REJECTED = "REJECTED";
}
