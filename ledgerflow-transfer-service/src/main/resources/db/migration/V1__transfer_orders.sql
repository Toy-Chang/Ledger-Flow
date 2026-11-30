CREATE TABLE transfer_orders (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    transfer_no VARCHAR(40) NOT NULL,
    request_id VARCHAR(64) NOT NULL,
    initiator_user_id BIGINT NOT NULL,
    from_account_id BIGINT NOT NULL,
    to_account_id BIGINT NOT NULL,
    amount DECIMAL(19, 2) NOT NULL,
    remark VARCHAR(255),
    status VARCHAR(20) NOT NULL,
    fail_code VARCHAR(32),
    fail_reason VARCHAR(255),
    dispatch_count INT NOT NULL DEFAULT 1,
    business_date DATE NOT NULL,
    version INT NOT NULL DEFAULT 0,
    created_at DATETIME(3) NOT NULL,
    updated_at DATETIME(3) NOT NULL,
    completed_at DATETIME(3),
    UNIQUE KEY uk_orders_transfer_no (transfer_no),
    UNIQUE KEY uk_orders_initiator_request (initiator_user_id, request_id),
    KEY idx_orders_status_updated (status, updated_at),
    KEY idx_orders_business_date (business_date, id),
    KEY idx_orders_initiator_created (initiator_user_id, created_at),
    CONSTRAINT chk_orders_amount_positive CHECK (amount > 0),
    CONSTRAINT chk_orders_distinct_accounts CHECK (from_account_id <> to_account_id)
);

CREATE TABLE transfer_status_history (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    transfer_no VARCHAR(40) NOT NULL,
    from_status VARCHAR(20),
    to_status VARCHAR(20) NOT NULL,
    reason VARCHAR(255),
    trace_id VARCHAR(64),
    created_at DATETIME(3) NOT NULL,
    KEY idx_history_transfer_no (transfer_no)
);
