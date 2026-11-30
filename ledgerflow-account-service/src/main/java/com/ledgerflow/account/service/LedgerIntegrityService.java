package com.ledgerflow.account.service;

import com.ledgerflow.account.mapper.LedgerIntegrityMapper;
import com.ledgerflow.common.internal.LedgerIntegrityReport;
import com.ledgerflow.common.internal.LedgerIntegrityReport.AccountImbalance;
import com.ledgerflow.common.internal.LedgerIntegrityReport.TransferAnomaly;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class LedgerIntegrityService {
    private final LedgerIntegrityMapper mapper;

    /** One REPEATABLE READ snapshot, so all aggregates describe the same moment. */
    @Transactional(readOnly = true)
    public LedgerIntegrityReport check() {
        Map<Long, AccountImbalance> imbalances = new LinkedHashMap<>();
        for (Map<String, Object> row : mapper.accountsWithSumMismatch()) {
            Long id = toLong(row.get("account_id"));
            imbalances.put(id, new AccountImbalance(id, dec(row.get("balance")), dec(row.get("ledger_sum")), null));
        }
        for (Map<String, Object> row : mapper.accountsWithLastEntryMismatch()) {
            Long id = toLong(row.get("account_id"));
            AccountImbalance prior = imbalances.get(id);
            imbalances.put(id, new AccountImbalance(id, dec(row.get("balance")),
                    prior == null ? null : prior.ledgerSum(), dec(row.get("last_balance_after"))));
        }
        List<TransferAnomaly> anomalies = new ArrayList<>();
        for (Map<String, Object> row : mapper.transfersWithBadPairs()) {
            long count = toLong(row.get("entry_count"));
            String kind = toLong(row.get("out_count")) > 1 || toLong(row.get("in_count")) > 1
                    ? "DUPLICATE_ENTRIES" : "UNBALANCED_PAIR";
            anomalies.add(new TransferAnomaly((String) row.get("transfer_no"), kind, count,
                    dec(row.get("out_amount")), dec(row.get("in_amount"))));
        }
        for (String transferNo : mapper.postingsWithoutEntries()) {
            anomalies.add(new TransferAnomaly(transferNo, "MISSING_ENTRIES", 0, BigDecimal.ZERO, BigDecimal.ZERO));
        }
        return new LedgerIntegrityReport(LocalDateTime.now(), mapper.countAccounts(), mapper.totalBalance(),
                mapper.totalTransferOut(), mapper.totalTransferIn(), new ArrayList<>(imbalances.values()), anomalies);
    }

    private static Long toLong(Object value) {
        return value == null ? 0L : ((Number) value).longValue();
    }

    private static BigDecimal dec(Object value) {
        return value == null ? null : new BigDecimal(value.toString());
    }
}
