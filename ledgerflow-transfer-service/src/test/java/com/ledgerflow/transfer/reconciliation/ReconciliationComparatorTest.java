package com.ledgerflow.transfer.reconciliation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.ledgerflow.common.internal.LedgerIntegrityReport;
import com.ledgerflow.common.internal.PostingView;
import com.ledgerflow.transfer.domain.TransferOrder;
import com.ledgerflow.transfer.domain.TransferStatus;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;

class ReconciliationComparatorTest {
    private final ReconciliationComparator comparator = new ReconciliationComparator();

    @Test
    void consistentPairsMatch() {
        var result = comparator.compare(
                List.of(order("TF1", TransferStatus.SUCCEEDED, "10.00"), order("TF2", TransferStatus.FAILED, "5.00")),
                List.of(posting("TF1", "POSTED", "10.00"), posting("TF2", "REJECTED", "5.00")), clean());
        assertEquals(2, result.matched());
        assertEquals(0, result.findings().size());
    }

    @Test
    void succeededWithoutPostingIsMissingPosting() {
        var f = single(List.of(order("TF1", TransferStatus.SUCCEEDED, "10.00")), List.of());
        assertEquals(DiscrepancyType.MISSING_POSTING, f.type());
        assertNull(f.autoTarget());
    }

    @Test
    void postingWithoutOrderIsDetected() {
        var f = single(List.of(), List.of(posting("TF9", "POSTED", "1.00")));
        assertEquals(DiscrepancyType.POSTING_WITHOUT_ORDER, f.type());
    }

    @Test
    void amountMismatchIsDetected() {
        var f = single(List.of(order("TF1", TransferStatus.SUCCEEDED, "10.00")), List.of(posting("TF1", "POSTED", "10.01")));
        assertEquals(DiscrepancyType.AMOUNT_MISMATCH, f.type());
    }

    @Test
    void openOrderWithFinalPostingIsAutoSyncable() {
        var f = single(List.of(order("TF1", TransferStatus.PENDING, "10.00")), List.of(posting("TF1", "POSTED", "10.00")));
        assertEquals(DiscrepancyType.STATUS_MISMATCH, f.type());
        assertEquals(TransferStatus.SUCCEEDED, f.autoTarget());
    }

    @Test
    void failedOrderWithPostedLedgerNeedsOperator() {
        var f = single(List.of(order("TF1", TransferStatus.FAILED, "10.00")), List.of(posting("TF1", "POSTED", "10.00")));
        assertEquals(DiscrepancyType.STATUS_MISMATCH, f.type());
        assertNull(f.autoTarget());
    }

    @Test
    void integrityReportProducesLedgerFindings() {
        var report = new LedgerIntegrityReport(LocalDateTime.now(), 2, new BigDecimal("10.00"), new BigDecimal("5.00"),
                new BigDecimal("5.00"),
                List.of(new LedgerIntegrityReport.AccountImbalance(7L, new BigDecimal("10.00"), new BigDecimal("9.00"), null)),
                List.of(new LedgerIntegrityReport.TransferAnomaly("TF3", "DUPLICATE_ENTRIES", 4,
                        new BigDecimal("10.00"), new BigDecimal("10.00"))));
        var result = comparator.compare(List.of(), List.of(), report);
        assertEquals(2, result.findings().size());
        assertEquals(DiscrepancyType.LEDGER_IMBALANCE, result.findings().get(0).type());
        assertEquals("ACC:7", result.findings().get(0).refKey());
        assertEquals(DiscrepancyType.DUPLICATE_POSTING, result.findings().get(1).type());
    }

    private ReconciliationComparator.Finding single(List<TransferOrder> orders, List<PostingView> postings) {
        var result = comparator.compare(orders, postings, clean());
        assertEquals(1, result.findings().size());
        return result.findings().get(0);
    }

    private static LedgerIntegrityReport clean() {
        return new LedgerIntegrityReport(LocalDateTime.now(), 0, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                List.of(), List.of());
    }

    private static TransferOrder order(String no, TransferStatus status, String amount) {
        TransferOrder o = new TransferOrder();
        o.setTransferNo(no);
        o.setStatus(status);
        o.setAmount(new BigDecimal(amount));
        o.setFromAccountId(1L);
        o.setToAccountId(2L);
        return o;
    }

    private static PostingView posting(String no, String status, String amount) {
        return new PostingView(1L, no, 1L, 2L, new BigDecimal(amount), status, null, null, LocalDate.now(), null, null);
    }
}
