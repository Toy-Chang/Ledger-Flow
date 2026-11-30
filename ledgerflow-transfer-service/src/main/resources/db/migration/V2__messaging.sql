-- Messaging infrastructure owned by the transfer service (same structure as in ledgerflow_account).

CREATE TABLE outbox_events (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    event_id VARCHAR(64) NOT NULL,
    aggregate_id VARCHAR(64) NOT NULL,
    event_type VARCHAR(64) NOT NULL,
    topic VARCHAR(128) NOT NULL,
    tag VARCHAR(64),
    message_key VARCHAR(128) NOT NULL,
    payload TEXT NOT NULL,
    trace_id VARCHAR(64),
    status VARCHAR(16) NOT NULL,
    attempts INT NOT NULL DEFAULT 0,
    next_attempt_at DATETIME(3) NOT NULL,
    last_error VARCHAR(500),
    created_at DATETIME(3) NOT NULL,
    sent_at DATETIME(3),
    UNIQUE KEY uk_outbox_event_id (event_id),
    KEY idx_outbox_status_next (status, next_attempt_at),
    KEY idx_outbox_aggregate (aggregate_id)
);

CREATE TABLE message_consume_log (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    consumer_group VARCHAR(128) NOT NULL,
    event_id VARCHAR(64) NOT NULL,
    message_key VARCHAR(128),
    consumed_at DATETIME(3) NOT NULL,
    UNIQUE KEY uk_consume_group_event (consumer_group, event_id)
);

CREATE TABLE dead_letter_messages (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    consumer_group VARCHAR(128) NOT NULL,
    topic VARCHAR(128) NOT NULL,
    tag VARCHAR(64),
    msg_id VARCHAR(128),
    event_id VARCHAR(64) NOT NULL,
    message_key VARCHAR(128),
    payload TEXT NOT NULL,
    trace_id VARCHAR(64),
    reconsume_times INT NOT NULL,
    last_error VARCHAR(500),
    status VARCHAR(16) NOT NULL,
    handled_by VARCHAR(64),
    note VARCHAR(255),
    created_at DATETIME(3) NOT NULL,
    updated_at DATETIME(3) NOT NULL,
    handled_at DATETIME(3),
    UNIQUE KEY uk_dead_letter_group_event (consumer_group, event_id),
    KEY idx_dead_letter_status (status)
);
