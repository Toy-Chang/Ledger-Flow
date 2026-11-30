# ARCHITECTURE — LedgerFlow 架构

本文描述已实现的架构。Phase 1 设计中的决策在实现时保持不变；实现中补充的内容（取消栅栏、7 类差错）已并入下文。

## 1. 模块与服务

```text
ledgerflow-parent (pom)
├── ledgerflow-common            公共库：ApiResponse、ErrorCode、BusinessException、Trace 过滤器、
│                                JWT 解析与过滤器、CurrentUser、事件契约、Money 工具
├── ledgerflow-messaging         基础设施库：RocketMQ 生产者、outbox relay、消费幂等模板、业务死信
├── ledgerflow-account-service   :8081  库 ledgerflow_account   （由 CoreLedger 迁移）
└── ledgerflow-transfer-service  :8082  库 ledgerflow_transfer  （新增，含 reconciliation 包）
```

| 服务 | 职责 | 拥有的数据 |
|---|---|---|
| Account Service | 用户/角色/认证（签发 JWT）、账户、出入账、划转记账、账务流水、冲正、审计、账务完整性检查、账户侧 outbox | users、roles、user_roles、accounts、account_transactions、transfer_postings、audit_logs、outbox_events、message_consume_log、dead_letter_messages |
| Transfer Service | 划转单、状态机、请求幂等、outbox、结果消费、超时恢复、日终对账、差错处理 | transfer_orders、transfer_status_history、outbox_events、message_consume_log、dead_letter_messages、recon_batches、recon_discrepancies |

`ledgerflow-common` 不放任何 Entity、Mapper 或业务 Service。`ledgerflow-messaging` 只含与业务无关的 outbox/消费日志/死信映射，表由各服务 Flyway 在自己的库中创建。

## 2. 关键决策

| # | 决策 | 原因 |
|---|---|---|
| D1 | 转出和转入账户都在 Account 库，扣款+入账在**一个本地事务**内完成 | 两个账户属于同一数据所有者，本地事务就能保证原子性，拆成分布式事务只会增加失败模式 |
| D2 | 跨服务协作用 Transactional Outbox + RocketMQ + 消费端持久化幂等 | 划转单在 Transfer 库，记账在 Account 库，两库之间只需要最终一致 |
| D3 | 不用 RocketMQ 事务消息 | 事务消息要求回查接口与本地事务表配合，本质上和 outbox 需要的东西相同；outbox 不依赖 MQ 特性，可审计、可重投、可在测试中直接断言 |
| D4 | 不用 Seata / TCC / Saga 框架 | 流程只有"下单 → 记账 → 回写结果"一步资金动作，不存在需要回滚的多个资金参与方；状态机 + 冲正已覆盖补偿需求 |
| D5 | 划转记账用 `SELECT ... FOR UPDATE`，按账户 id 升序加锁；出入账保留 CoreLedger 乐观锁 | MQ 消费端遇到乐观锁冲突只能重投，热点账户会造成重试风暴；悲观锁在短事务内排队更稳定。升序加锁避免 A→B 与 B→A 并发死锁 |
| D6 | 业务死信表代替直接消费 broker `%DLQ%` 主题 | 消费次数达到上限时写入本地 `dead_letter_messages` 并确认，管理员可查询和重投；不依赖 DLQ 主题读权限 |
| D7 | 超时恢复先回查 Account 内部接口，查不到才重新下发 | 避免"消息丢了"和"消息还在路上"两种情况误判；记账按划转单号唯一，重复下发安全 |
| D8 | 对账模块放在 Transfer Service 内（`reconciliation` 包） | 对账以划转单为主线，数据从 Account 内部接口拉取，不直连对方数据库；数据量和部署规模不需要独立服务 |
| D9 | 不引入 Spring Cloud Gateway、Nacos、Sentinel、OpenFeign | 只有两个服务、地址固定；本机 8 GB 内存还要运行 MySQL、Redis、RocketMQ。服务间只有 Transfer → Account 的少量内部查询，用 Spring `RestClient` + 超时即可。这些组件写入"可选优化"而不是空配置 |
| D10 | 引入 Actuator + Micrometer Prometheus | 健康检查用于 Compose；outbox 积压、划转结果、死信数量是有业务意义的指标 |
| D12 | 人工取消先写账务侧栅栏再改订单 | 只改订单为 FAILED 时，仍在途的命令可能之后记账，造成"订单失败但钱已划走" |
| D11 | Trace ID：HTTP 头 `X-Request-Id` → MDC → MQ 消息属性 `traceId` → 消费端 MDC | 不引入完整链路追踪系统也能串起一次划转的全部日志 |

## 3. 划转主流程

```mermaid
sequenceDiagram
    participant C as Client
    participant T as Transfer Service
    participant TDB as transfer DB
    participant MQ as RocketMQ
    participant A as Account Service
    participant ADB as account DB
    C->>T: POST /api/v1/transfers (JWT, requestId)
    T->>TDB: TX{ insert transfer_orders(PENDING) + outbox(TRANSFER_REQUESTED) }
    T-->>C: 202 transferNo, PENDING
    T->>MQ: outbox relay 发送 ledgerflow-transfer-command
    T->>TDB: outbox SENT
    MQ->>A: consume command
    A->>ADB: TX{ consume_log + 锁两账户 + 改余额 + 两条流水 + posting(POSTED/REJECTED) + outbox(result) }
    A->>MQ: outbox relay 发送 ledgerflow-transfer-result
    MQ->>T: consume result
    T->>TDB: TX{ consume_log + 条件更新 PENDING→SUCCEEDED/FAILED + status_history }
    C->>T: GET /api/v1/transfers/{transferNo}
```

## 4. 异常场景处理

| 场景 | 处理 |
|---|---|
| 数据库提交成功，消息未发送 | outbox 行仍为 `NEW`，relay 下次轮询发送；服务重启后继续 |
| 消息发送成功，outbox 状态未更新 | 下次会再次发送；消费端按 `eventId` 和划转单号去重 |
| 消息重复投递 / ACK 丢失 | `message_consume_log(consumer_group, event_id)` 唯一键 + `transfer_postings.transfer_no` 唯一键 |
| 消费端事务回滚 | 消费记录与业务数据同事务回滚，返回 `RECONSUME_LATER`，消息重投 |
| 重试耗尽 | 第 N 次消费失败时写 `dead_letter_messages` 并确认；划转单仍为 `PENDING`，由恢复任务回查/重发或转人工 |
| 消息乱序 / 迟到 | 状态更新用 `UPDATE ... WHERE status IN (允许的前置状态)`，终态不会被覆盖 |
| 发送持续失败 | outbox 指数退避；超过最大次数标记 `FAILED`，管理员接口重置为 `NEW` |
| 划转长时间 `PENDING` | 恢复任务回查 Account；已记账则回写结果；未记账则重新下发（共最多 `max-dispatch` 次）；耗尽转 `MANUAL_REVIEW` |
| `MANUAL_REVIEW` 的处理 | 管理员 `recheck`：有记账结果则回写；`cancel`：先在 Account 侧写入 `REJECTED(CANCELLED)` 记账"栅栏"，之后到达的命令看到已有记账直接忽略，资金不会再移动，然后订单转 `FAILED` |
| Account Service 宕机 | 命令积压在 MQ；恢复后继续消费；回查失败的轮次跳过，不改状态 |
| 消息积压 | 消费端并发度可配；outbox 积压数暴露为指标 |
| 对账发现差错 | 写 `recon_discrepancies`；可安全自动处理的只同步状态，资金类差错人工处理 |

## 5. 资金不变量

1. 每个账户：`balance = Σ(入方向流水金额) − Σ(出方向流水金额)`，且最后一条流水 `balance_after = balance`。
2. 每个已记账划转：恰好一条 `TRANSFER_OUT` 和一条 `TRANSFER_IN`，金额相等。
3. 所有划转流水：`Σ TRANSFER_OUT = Σ TRANSFER_IN`（冲正同理）。
4. 余额 ≥ 0。
5. 每个划转单号在 `transfer_postings` 中至多一行。

不变量 1–3 由 Account Service 的账务完整性检查（`/internal/ledger/integrity`）计算，并由对账任务记录差错。

## 6. 安全

- JWT 由 Account Service 签发，两服务用同一 `JWT_SECRET` 验签（HS256）。
- `/internal/**` 不接受 JWT，只接受 `X-Internal-Token`（环境变量 `INTERNAL_TOKEN`），不对外暴露端口时仍做校验。
- 划转创建时 Transfer Service 只做格式校验；账户归属在 Account Service 记账时按事件中的 `initiatorUserId` 校验。

## 7. 部署

`deploy/docker-compose.yml`：mysql、redis、rocketmq-namesrv、rocketmq-broker、account-service、transfer-service；可选 profile `observability` 增加 Prometheus。
MySQL 一个实例承载两个库，每个服务使用自己的数据库用户，只授权自己的库。

## 8. 对账规则（`ReconciliationComparator`）

| 订单 \ 记账 | 无记账 | POSTED | REJECTED | REVERSED |
|---|---|---|---|---|
| SUCCEEDED | `MISSING_POSTING`（人工） | 一致 | `STATUS_MISMATCH`（人工） | `STATUS_MISMATCH`（人工） |
| FAILED | `STATUS_MISMATCH`（人工，未动钱） | `STATUS_MISMATCH`（人工，可冲正） | 一致 | 一致（已冲正，净额为 0） |
| PENDING / MANUAL_REVIEW | `MISSING_POSTING`（人工） | `STATUS_MISMATCH`，**自动**同步为 SUCCEEDED | `STATUS_MISMATCH`，**自动**同步为 FAILED | `STATUS_MISMATCH`（人工） |
| 无订单 | — | `POSTING_WITHOUT_ORDER`（人工，可冲正） | `POSTING_WITHOUT_ORDER` | `POSTING_WITHOUT_ORDER` |

金额不同记 `AMOUNT_MISMATCH`，账户不同记 `ACCOUNT_MISMATCH`。账务完整性检查产生 `LEDGER_IMBALANCE`（余额≠流水、流水不成对、全局转出≠转入）和 `DUPLICATE_POSTING`（同一划转多于一条转出或转入）。

人工动作（`DiscrepancyService`）：`SYNC_STATUS`（重新回查后同步非终态订单）、`REVERSE_POSTING`（订单不存在或为 FAILED 时冲正，`requestId = RECON-{差错id}`，同一划转只能冲正一次）、`CLOSE`（必须填写备注）。差错行带 `@Version`，两人同时处理时只有一人成功。

## 9. API

| 服务 | 方法与路径 | 权限 |
|---|---|---|
| account | CoreLedger 原有 12 个接口（`/api/v1/auth/**`、`/api/v1/users/me`、`/api/v1/accounts/**`、`/api/v1/admin/{users,accounts,audit-logs}`） | 同 CoreLedger |
| account | `GET /internal/v1/postings/{transferNo}`、`GET /internal/v1/postings?businessDate=&afterId=&limit=`、`GET /internal/v1/ledger/integrity`、`POST /internal/v1/postings/{transferNo}/reversal`、`POST /internal/v1/postings/{transferNo}/cancellation` | `X-Internal-Token` |
| transfer | `POST /api/v1/transfers`（新建 202，重放 200）、`GET /api/v1/transfers/{transferNo}`、`GET /api/v1/transfers` | 登录用户（只看自己的，管理员看全部） |
| transfer | `POST /api/v1/admin/transfers/recovery`、`POST /api/v1/admin/transfers/{no}/recheck`、`POST /api/v1/admin/transfers/{no}/cancel` | `ROLE_ADMIN` |
| transfer | `POST/GET /api/v1/admin/reconciliation/runs?date=`、`GET /api/v1/admin/reconciliation/discrepancies`、`POST /api/v1/admin/reconciliation/discrepancies/{id}/resolve` | `ROLE_ADMIN` |
| 两者 | `GET /api/v1/admin/messaging/outbox?status=`、`POST .../outbox/{id}/retry`、`GET .../dead-letters`、`POST .../dead-letters/{id}/redrive`、`POST .../dead-letters/{id}/ignore` | `ROLE_ADMIN` |
| 两者 | `/actuator/health`、`/actuator/prometheus`、`/swagger-ui.html` | 公开 |

## 10. 指标

`ledgerflow.outbox.pending`（gauge）、`ledgerflow.outbox.published`、`ledgerflow.outbox.publish.failures`、`ledgerflow.outbox.exhausted`、`ledgerflow.messages.consumed{group,outcome}`、`ledgerflow.postings{result}`、`ledgerflow.transfers.transitions{to}`、`ledgerflow.transfers.result.conflicts`。
