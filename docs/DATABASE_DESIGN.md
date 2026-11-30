# DATABASE_DESIGN — 数据所有权与表设计

一个 MySQL 8 实例，两个逻辑库，两个数据库用户（`deploy/mysql/init/01-databases.sql`）：

| 库 | 用户 | 只能访问 | 迁移目录 |
|---|---|---|---|
| `ledgerflow_account` | `lf_account` | `ledgerflow_account.*` | `ledgerflow-account-service/src/main/resources/db/migration` |
| `ledgerflow_transfer` | `lf_transfer` | `ledgerflow_transfer.*` | `ledgerflow-transfer-service/src/main/resources/db/migration` |

跨库不建外键、不做 JOIN。Transfer Service 需要账务数据时调用 Account Service 的 `/internal/**` 接口。
所有金额列为 `DECIMAL(19,2)`；新增表的时间列为 `DATETIME(3)`，存 UTC。

## 1. ledgerflow_account

### 1.1 沿用 CoreLedger（V1、V2 原样保留）

`users`、`roles`、`user_roles`、`accounts`、`account_transactions`、`audit_logs`，结构与索引见归档的 CoreLedger 文档和 `V1__init_schema.sql`。

### 1.2 V3：划转记账

| 变更 | 内容 | 目的 |
|---|---|---|
| `account_transactions.biz_no VARCHAR(40) NULL` + `idx_transactions_biz_no` | 划转/冲正流水记录划转单号 | 按单号核对两条流水 |
| `accounts` 增加 `CHECK (balance >= 0)` | 数据库级非负约束 | 应用校验之外的最后防线 |
| 新表 `transfer_postings` | 见下表 | 划转记账结果，记账幂等，对账数据源 |

`transfer_postings`

| 列 | 类型 | 说明 |
|---|---|---|
| `transfer_no` | VARCHAR(40) | **UNIQUE**，一个划转单最多记账一次 |
| `from_account_id`、`to_account_id` | BIGINT | |
| `amount` | DECIMAL(19,2) | |
| `initiator_user_id` | BIGINT | 发起人，用于归属校验 |
| `business_date` | DATE | 划转单业务日期（来自事件），对账按此分组 |
| `status` | VARCHAR(16) | `POSTED` / `REJECTED` / `REVERSED`（`REJECTED` 也用于人工取消的"栅栏"记录，`reject_code = CANCELLED`） |
| `reject_code`、`reject_reason` | | 业务拒绝原因 |
| `posted_at`、`reversed_at` | DATETIME(3) | |
| `reversal_request_id` | VARCHAR(64) | 冲正请求号 |

索引：`uk_postings_transfer_no`、`idx_postings_business_date`。

流水约定：划转产生 `TRANSFER_OUT`（转出账户）和 `TRANSFER_IN`（转入账户），`request_id = 'TRF:' + transfer_no`；冲正产生 `REVERSAL_OUT`（原转入账户）和 `REVERSAL_IN`（原转出账户），`request_id = 'REV:' + transfer_no`。
原有 `UK(account_id, request_id)` 因此同时防止重复记账和重复冲正。

### 1.3 V4：消息基础设施（两库结构相同）

| 表 | 关键约束 | 用途 |
|---|---|---|
| `outbox_events` | `UK(event_id)`、`idx(status, next_attempt_at)` | 待发送事件；状态 `NEW` / `SENT` / `FAILED`；`attempts`、`last_error` 记录重试 |
| `message_consume_log` | `UK(consumer_group, event_id)` | 消费幂等，与业务数据同事务写入 |
| `dead_letter_messages` | `UK(consumer_group, event_id)` | 消费重试耗尽的消息；状态 `NEW` / `REDRIVEN` / `IGNORED` |

## 2. ledgerflow_transfer

### V1：划转单

`transfer_orders`

| 列 | 说明 |
|---|---|
| `transfer_no` | **UNIQUE**，`TF` + 时间戳 + 随机数 |
| `initiator_user_id`、`request_id` | **UNIQUE(initiator_user_id, request_id)**，请求幂等 |
| `from_account_id`、`to_account_id`、`amount`、`remark` | `CHECK (amount > 0)`、`CHECK (from_account_id <> to_account_id)` |
| `status` | `PENDING` / `SUCCEEDED` / `FAILED` / `MANUAL_REVIEW` |
| `fail_code`、`fail_reason` | |
| `dispatch_count` | 命令下发次数（首次为 1，恢复任务每次重发 +1） |
| `business_date` | 业务日期（`Asia/Shanghai` 时区的创建日期） |
| `version` | 乐观锁版本 |
| `created_at`、`updated_at`、`completed_at` | |

索引：`idx_orders_status_updated(status, updated_at)` 供恢复任务扫描；`idx_orders_business_date` 供对账。

`transfer_status_history`：`transfer_no`、`from_status`、`to_status`、`reason`、`trace_id`、`created_at`，每次状态变化追加一行。

### V2：消息基础设施

与 1.3 相同的三张表。

### V3：对账

`recon_batches`：一次对账运行。`recon_date`、`status`（`RUNNING` / `COMPLETED` / `FAILED`）、`order_count`、`posting_count`、`matched_count`、`discrepancy_count`、`auto_resolved_count`、`triggered_by`、`started_at`、`finished_at`、`error`。

`recon_discrepancies`

| 列 | 说明 |
|---|---|
| `batch_id`、`recon_date` | |
| `type` | `MISSING_POSTING`、`POSTING_WITHOUT_ORDER`、`AMOUNT_MISMATCH`、`ACCOUNT_MISMATCH`、`STATUS_MISMATCH`、`DUPLICATE_POSTING`、`LEDGER_IMBALANCE` |
| `ref_key` | 划转单号；`ACC:{accountId}`（余额与流水不符）；`GLOBAL:TRANSFER_TOTALS`（全局转出≠转入） |
| `order_status`、`posting_status`、`order_amount`、`posting_amount`、`detail` | 差错证据 |
| `status` | `OPEN` / `RESOLVED` |
| `resolution` | `AUTO_SYNC_STATUS`、`AUTO_CLEARED`（重跑时差错已消失）、`SYNC_STATUS`、`REVERSED`、`MANUAL_CLOSED` |
| `handled_by`、`handled_at`、`note`、`version` | 处理记录；`version` 防止并发重复处理 |

约束：`UK(recon_date, type, ref_key)`，同一天重复对账不会重复登记同一差错。

## 3. 迁移策略

- account 库：V1、V2 是 CoreLedger 原脚本，未修改；已有 CoreLedger 数据库改名为 `ledgerflow_account` 后可直接执行 V3、V4。
- 新增列都允许 NULL 或带默认值，迁移不需要回填数据。
- 上线前备份；Flyway 不使用 `clean`。
