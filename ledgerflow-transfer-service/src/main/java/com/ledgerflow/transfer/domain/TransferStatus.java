package com.ledgerflow.transfer.domain;

import java.util.EnumSet;
import java.util.Set;

/**
 * Transfer lifecycle.
 * <pre>
 * PENDING --posted--> SUCCEEDED
 * PENDING --rejected--> FAILED
 * PENDING --no posting after max dispatches--> MANUAL_REVIEW
 * MANUAL_REVIEW --posting found / operator cancel--> SUCCEEDED | FAILED
 * </pre>
 * SUCCEEDED and FAILED are terminal: a late or out-of-order result can never move an order back.
 */
public enum TransferStatus {
    PENDING,
    SUCCEEDED,
    FAILED,
    MANUAL_REVIEW;

    public boolean isTerminal() {
        return this == SUCCEEDED || this == FAILED;
    }

    public boolean canTransitTo(TransferStatus target) {
        return allowedTargets().contains(target);
    }

    public Set<TransferStatus> allowedTargets() {
        return switch (this) {
            case PENDING -> EnumSet.of(SUCCEEDED, FAILED, MANUAL_REVIEW);
            case MANUAL_REVIEW -> EnumSet.of(SUCCEEDED, FAILED);
            case SUCCEEDED, FAILED -> EnumSet.noneOf(TransferStatus.class);
        };
    }
}
