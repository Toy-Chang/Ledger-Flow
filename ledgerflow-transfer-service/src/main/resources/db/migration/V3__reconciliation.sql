CREATE TABLE recon_batches (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    recon_date DATE NOT NULL,
    status VARCHAR(16) NOT NULL,
    order_count INT NOT NULL DEFAULT 0,
    posting_count INT NOT NULL DEFAULT 0,
    matched_count INT NOT NULL DEFAULT 0,
    discrepancy_count INT NOT NULL DEFAULT 0,
    auto_resolved_count INT NOT NULL DEFAULT 0,
    triggered_by VARCHAR(64) NOT NULL,
    error VARCHAR(500),
    started_at DATETIME(3) NOT NULL,
    finished_at DATETIME(3),
    KEY idx_recon_batches_date (recon_date)
);

CREATE TABLE recon_discrepancies (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    batch_id BIGINT NOT NULL,
    recon_date DATE NOT NULL,
    type VARCHAR(32) NOT NULL,
    ref_key VARCHAR(64) NOT NULL,
    order_status VARCHAR(20),
    posting_status VARCHAR(16),
    order_amount DECIMAL(19, 2),
    posting_amount DECIMAL(19, 2),
    detail VARCHAR(500),
    status VARCHAR(16) NOT NULL,
    resolution VARCHAR(32),
    handled_by VARCHAR(64),
    handled_at DATETIME(3),
    note VARCHAR(255),
    version INT NOT NULL DEFAULT 0,
    created_at DATETIME(3) NOT NULL,
    updated_at DATETIME(3) NOT NULL,
    UNIQUE KEY uk_recon_discrepancy (recon_date, type, ref_key),
    KEY idx_recon_discrepancy_status (status, recon_date)
);
