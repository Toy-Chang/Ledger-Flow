package com.ledgerflow.account.enums;

public enum TransactionType {
    DEPOSIT(true),
    WITHDRAW(false),
    TRANSFER_IN(true),
    TRANSFER_OUT(false),
    /** Credit back to the original source account when a posted transfer is reversed. */
    REVERSAL_IN(true),
    /** Debit from the original target account when a posted transfer is reversed. */
    REVERSAL_OUT(false);

    private final boolean credit;

    TransactionType(boolean credit) {
        this.credit = credit;
    }

    public boolean isCredit() {
        return credit;
    }
}
