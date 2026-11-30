package com.ledgerflow.transfer.reconciliation;

public enum DiscrepancyType {
    /** Order SUCCEEDED (or still open) but the ledger has no posting. */
    MISSING_POSTING,
    /** The ledger has a posting for which no order exists. */
    POSTING_WITHOUT_ORDER,
    AMOUNT_MISMATCH,
    ACCOUNT_MISMATCH,
    /** Order status and posting status disagree. */
    STATUS_MISMATCH,
    /** More than one TRANSFER_OUT or TRANSFER_IN entry for one transfer. */
    DUPLICATE_POSTING,
    /** Account balance differs from its entries, or a transfer's entries do not form one balanced pair. */
    LEDGER_IMBALANCE
}
