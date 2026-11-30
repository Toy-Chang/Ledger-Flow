package com.ledgerflow.transfer.reconciliation;

import com.ledgerflow.common.internal.LedgerIntegrityReport;
import com.ledgerflow.common.internal.PostingView;
import com.ledgerflow.transfer.domain.TransferOrder;
import com.ledgerflow.transfer.domain.TransferStatus;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Pure comparison of one business date's transfer orders against the ledger's postings, plus the global ledger
 * integrity report. No I/O, so every rule is unit-testable.
 *
 * <p>{@code autoTarget} is set only where fixing the order status is provably safe: the ledger already holds a
 * final answer (POSTED/REJECTED) and the order is not terminal yet. Anything that would need money to move is
 * left for an operator.
 */
public final class ReconciliationComparator {

    public record Finding(DiscrepancyType type, String refKey, String orderStatus, String postingStatus,
                          BigDecimal orderAmount, BigDecimal postingAmount, String detail, TransferStatus autoTarget) {
    }

    public record Result(int matched, List<Finding> findings) {
    }

    public Result compare(List<TransferOrder> orders, List<PostingView> postings, LedgerIntegrityReport integrity) {
        Map<String, PostingView> postingByNo = new HashMap<>();
        for (PostingView p : postings) {
            postingByNo.put(p.transferNo(), p);
        }
        List<Finding> findings = new ArrayList<>();
        int matched = 0;
        for (TransferOrder order : orders) {
            PostingView posting = postingByNo.remove(order.getTransferNo());
            Finding finding = compareOne(order, posting);
            if (finding == null) {
                matched++;
            } else {
                findings.add(finding);
            }
        }
        for (PostingView orphan : postingByNo.values()) {
            findings.add(new Finding(DiscrepancyType.POSTING_WITHOUT_ORDER, orphan.transferNo(), null, orphan.status(),
                    null, orphan.amount(), "ledger posting has no transfer order", null));
        }
        if (integrity != null) {
            addIntegrityFindings(integrity, findings);
        }
        return new Result(matched, findings);
    }

    private Finding compareOne(TransferOrder order, PostingView posting) {
        String no = order.getTransferNo();
        TransferStatus status = order.getStatus();
        if (posting == null) {
            if (status == TransferStatus.FAILED) {
                // Every ledger rejection writes a REJECTED posting, so a FAILED order without one is inconsistent,
                // though no money moved.
                return finding(DiscrepancyType.STATUS_MISMATCH, order, null, "FAILED order has no ledger posting", null);
            }
            String detail = status == TransferStatus.SUCCEEDED
                    ? "SUCCEEDED order has no ledger posting" : status + " order not posted by end of day";
            return finding(DiscrepancyType.MISSING_POSTING, order, null, detail, null);
        }
        if (order.getAmount().compareTo(posting.amount()) != 0) {
            return finding(DiscrepancyType.AMOUNT_MISMATCH, order, posting, "order and posting amounts differ", null);
        }
        if (!Objects.equals(order.getFromAccountId(), posting.fromAccountId())
                || !Objects.equals(order.getToAccountId(), posting.toAccountId())) {
            return finding(DiscrepancyType.ACCOUNT_MISMATCH, order, posting, "order and posting accounts differ", null);
        }
        String ps = posting.status();
        boolean open = status == TransferStatus.PENDING || status == TransferStatus.MANUAL_REVIEW;
        if (status == TransferStatus.SUCCEEDED && PostingView.POSTED.equals(ps)) {
            return null;
        }
        if (status == TransferStatus.FAILED && PostingView.REJECTED.equals(ps)) {
            return null;
        }
        if (status == TransferStatus.FAILED && PostingView.REVERSED.equals(ps)) {
            // Money moved for a failed order and was returned by a reversal: net effect zero, already handled.
            return null;
        }
        if (open && PostingView.POSTED.equals(ps)) {
            return finding(DiscrepancyType.STATUS_MISMATCH, order, posting, "ledger posted, order still " + status,
                    TransferStatus.SUCCEEDED);
        }
        if (open && PostingView.REJECTED.equals(ps)) {
            return finding(DiscrepancyType.STATUS_MISMATCH, order, posting, "ledger rejected, order still " + status,
                    TransferStatus.FAILED);
        }
        return finding(DiscrepancyType.STATUS_MISMATCH, order, posting, "order " + status + " vs posting " + ps, null);
    }

    private void addIntegrityFindings(LedgerIntegrityReport report, List<Finding> findings) {
        for (LedgerIntegrityReport.AccountImbalance a : report.accountImbalances()) {
            findings.add(new Finding(DiscrepancyType.LEDGER_IMBALANCE, "ACC:" + a.accountId(), null, null, a.balance(),
                    a.ledgerSum() != null ? a.ledgerSum() : a.lastBalanceAfter(),
                    "balance=" + a.balance() + " ledgerSum=" + a.ledgerSum() + " lastBalanceAfter=" + a.lastBalanceAfter(),
                    null));
        }
        for (LedgerIntegrityReport.TransferAnomaly t : report.transferAnomalies()) {
            DiscrepancyType type = "DUPLICATE_ENTRIES".equals(t.kind())
                    ? DiscrepancyType.DUPLICATE_POSTING : DiscrepancyType.LEDGER_IMBALANCE;
            findings.add(new Finding(type, t.transferNo(), null, null, t.outAmount(), t.inAmount(),
                    t.kind() + " entries=" + t.entryCount(), null));
        }
        if (report.totalTransferOut().compareTo(report.totalTransferIn()) != 0) {
            findings.add(new Finding(DiscrepancyType.LEDGER_IMBALANCE, "GLOBAL:TRANSFER_TOTALS", null, null,
                    report.totalTransferOut(), report.totalTransferIn(), "sum(TRANSFER_OUT) != sum(TRANSFER_IN)", null));
        }
    }

    private static Finding finding(DiscrepancyType type, TransferOrder order, PostingView posting, String detail,
                                   TransferStatus autoTarget) {
        return new Finding(type, order.getTransferNo(), order.getStatus().name(), posting == null ? null : posting.status(),
                order.getAmount(), posting == null ? null : posting.amount(), detail, autoTarget);
    }
}
