package com.ledgerflow.account.mapper;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

/** Read-only aggregate queries that check the ledger invariants. Full scans: intended for a daily batch. */
@Mapper
public interface LedgerIntegrityMapper {
    /** Invariant 1a: balance equals the signed sum of all entries of the account. */
    @Select("""
            SELECT a.id AS account_id, a.balance AS balance,
                   COALESCE(SUM(CASE WHEN t.transaction_type IN ('DEPOSIT','TRANSFER_IN','REVERSAL_IN') THEN t.amount
                                     WHEN t.transaction_type IS NULL THEN 0 ELSE -t.amount END), 0) AS ledger_sum
            FROM accounts a LEFT JOIN account_transactions t ON t.account_id = a.id
            GROUP BY a.id, a.balance
            HAVING a.balance <> ledger_sum
            """)
    List<Map<String, Object>> accountsWithSumMismatch();

    /** Invariant 1b: the latest entry's balance_after equals the current balance. */
    @Select("""
            SELECT a.id AS account_id, a.balance AS balance, t.balance_after AS last_balance_after
            FROM accounts a
            JOIN account_transactions t ON t.id = (SELECT MAX(id) FROM account_transactions WHERE account_id = a.id)
            WHERE t.balance_after <> a.balance
            """)
    List<Map<String, Object>> accountsWithLastEntryMismatch();

    /** Invariant 2: each transfer has exactly one TRANSFER_OUT and one TRANSFER_IN of equal amount. */
    @Select("""
            SELECT biz_no AS transfer_no, COUNT(*) AS entry_count,
                   SUM(CASE WHEN transaction_type = 'TRANSFER_OUT' THEN amount ELSE 0 END) AS out_amount,
                   SUM(CASE WHEN transaction_type = 'TRANSFER_IN' THEN amount ELSE 0 END) AS in_amount,
                   SUM(CASE WHEN transaction_type = 'TRANSFER_OUT' THEN 1 ELSE 0 END) AS out_count,
                   SUM(CASE WHEN transaction_type = 'TRANSFER_IN' THEN 1 ELSE 0 END) AS in_count
            FROM account_transactions
            WHERE biz_no IS NOT NULL AND transaction_type IN ('TRANSFER_OUT','TRANSFER_IN')
            GROUP BY biz_no
            HAVING out_count <> 1 OR in_count <> 1 OR out_amount <> in_amount
            """)
    List<Map<String, Object>> transfersWithBadPairs();

    /** Postings that claim money moved but have no TRANSFER_OUT entry. */
    @Select("""
            SELECT p.transfer_no AS transfer_no
            FROM transfer_postings p
            LEFT JOIN account_transactions t ON t.biz_no = p.transfer_no AND t.transaction_type = 'TRANSFER_OUT'
            WHERE p.status IN ('POSTED','REVERSED') AND t.id IS NULL
            """)
    List<String> postingsWithoutEntries();

    @Select("SELECT COUNT(*) FROM accounts")
    long countAccounts();

    @Select("SELECT COALESCE(SUM(balance), 0) FROM accounts")
    BigDecimal totalBalance();

    @Select("SELECT COALESCE(SUM(amount), 0) FROM account_transactions WHERE transaction_type = 'TRANSFER_OUT'")
    BigDecimal totalTransferOut();

    @Select("SELECT COALESCE(SUM(amount), 0) FROM account_transactions WHERE transaction_type = 'TRANSFER_IN'")
    BigDecimal totalTransferIn();
}
