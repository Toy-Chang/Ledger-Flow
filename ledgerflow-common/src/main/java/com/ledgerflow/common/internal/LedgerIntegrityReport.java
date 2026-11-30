package com.ledgerflow.common.internal;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Result of checking the ledger invariants on the account database.
 *
 * @param accountImbalances  accounts whose balance differs from the signed sum of their entries or from the
 *                           balance_after of their latest entry
 * @param transferAnomalies  transfers whose TRANSFER_OUT/TRANSFER_IN entries are not exactly one matching pair
 */
public record LedgerIntegrityReport(
        LocalDateTime checkedAt,
        long accountCount,
        BigDecimal totalBalance,
        BigDecimal totalTransferOut,
        BigDecimal totalTransferIn,
        List<AccountImbalance> accountImbalances,
        List<TransferAnomaly> transferAnomalies
) {
    public boolean clean() {
        return accountImbalances.isEmpty() && transferAnomalies.isEmpty()
                && totalTransferOut.compareTo(totalTransferIn) == 0;
    }

    public record AccountImbalance(Long accountId, BigDecimal balance, BigDecimal ledgerSum, BigDecimal lastBalanceAfter) {
    }

    /**
     * @param kind {@code DUPLICATE_ENTRIES}, {@code UNBALANCED_PAIR} or {@code MISSING_ENTRIES}
     */
    public record TransferAnomaly(String transferNo, String kind, long entryCount, BigDecimal outAmount, BigDecimal inAmount) {
    }
}
