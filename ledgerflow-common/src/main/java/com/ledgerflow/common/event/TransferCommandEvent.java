package com.ledgerflow.common.event;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

/**
 * Command to post a transfer. {@code eventId} identifies this message (a re-dispatch gets a new one);
 * {@code transferNo} identifies the business operation and is what the ledger deduplicates on.
 */
public record TransferCommandEvent(
        String eventId,
        String transferNo,
        Long initiatorUserId,
        Long fromAccountId,
        Long toAccountId,
        BigDecimal amount,
        String remark,
        LocalDate businessDate,
        Instant occurredAt
) {
}
