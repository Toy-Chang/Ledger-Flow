package com.ledgerflow.transfer.domain;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class TransferStatusTest {
    @Test
    void pendingCanReachEveryOtherState() {
        assertTrue(TransferStatus.PENDING.canTransitTo(TransferStatus.SUCCEEDED));
        assertTrue(TransferStatus.PENDING.canTransitTo(TransferStatus.FAILED));
        assertTrue(TransferStatus.PENDING.canTransitTo(TransferStatus.MANUAL_REVIEW));
    }

    @Test
    void terminalStatesNeverChange() {
        for (TransferStatus target : TransferStatus.values()) {
            assertFalse(TransferStatus.SUCCEEDED.canTransitTo(target));
            assertFalse(TransferStatus.FAILED.canTransitTo(target));
        }
    }

    @Test
    void manualReviewCannotGoBackToPending() {
        assertFalse(TransferStatus.MANUAL_REVIEW.canTransitTo(TransferStatus.PENDING));
        assertTrue(TransferStatus.MANUAL_REVIEW.canTransitTo(TransferStatus.SUCCEEDED));
    }
}
