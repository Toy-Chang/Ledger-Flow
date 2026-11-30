package com.ledgerflow.common.event;

public final class MessageTopics {
    /** Transfer Service -> Account Service: execute the ledger posting of a transfer order. */
    public static final String TRANSFER_COMMAND = "ledgerflow-transfer-command";
    /** Account Service -> Transfer Service: result of a posting. */
    public static final String TRANSFER_RESULT = "ledgerflow-transfer-result";

    public static final String TAG_TRANSFER_REQUESTED = "TransferRequested";
    public static final String TAG_TRANSFER_POSTED = "TransferPosted";
    public static final String TAG_TRANSFER_REJECTED = "TransferRejected";

    private MessageTopics() {
    }
}
