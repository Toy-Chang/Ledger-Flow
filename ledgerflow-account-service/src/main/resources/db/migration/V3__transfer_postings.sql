-- LedgerFlow: transfer postings on top of the unchanged CoreLedger V1/V2 schema.

ALTER TABLE account_transactions
    ADD COLUMN biz_no VARCHAR(40) NULL AFTER request_id,
    ADD KEY idx_transactions_biz_no (biz_no);

-- Database-level backstop for the "balance never negative" invariant.
ALTER TABLE accounts
    ADD CONSTRAINT chk_accounts_balance_non_negative CHECK (balance >= 0);

CREATE TABLE transfer_postings (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    transfer_no VARCHAR(40) NOT NULL,
    from_account_id BIGINT NOT NULL,
    to_account_id BIGINT NOT NULL,
    amount DECIMAL(19, 2) NOT NULL,
    initiator_user_id BIGINT NOT NULL,
    business_date DATE NOT NULL,
    status VARCHAR(16) NOT NULL,
    reject_code VARCHAR(32),
    reject_reason VARCHAR(255),
    posted_at DATETIME(3),
    reversed_at DATETIME(3),
    reversal_request_id VARCHAR(64),
    created_at DATETIME(3) NOT NULL,
    updated_at DATETIME(3) NOT NULL,
    UNIQUE KEY uk_postings_transfer_no (transfer_no),
    KEY idx_postings_business_date (business_date, id)
);
