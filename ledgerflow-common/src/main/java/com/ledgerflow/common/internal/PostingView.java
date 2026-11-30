package com.ledgerflow.common.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** Account-side posting record of a transfer, exposed on the internal API. */
public record PostingView(
        Long id,
        String transferNo,
        Long fromAccountId,
        Long toAccountId,
        BigDecimal amount,
        String status,
        String rejectCode,
        String rejectReason,
        LocalDate businessDate,
        LocalDateTime postedAt,
        LocalDateTime reversedAt
) {
    public static final String POSTED = "POSTED";
    public static final String REJECTED = "REJECTED";
    public static final String REVERSED = "REVERSED";
}
