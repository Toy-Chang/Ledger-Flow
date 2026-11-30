# LedgerFlow｜企业级分布式资金账务与结算系统

> Distributed Enterprise Ledger & Settlement System — a Java 17 / Spring Boot 3 microservice system evolved from CoreLedger, focused on **atomic ledger posting, reliable messaging, idempotency, transfer state management, recovery, reconciliation and auditability**.

![Java](https://img.shields.io/badge/Java-17-orange) ![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.3.5-6DB33F) ![MySQL](https://img.shields.io/badge/MySQL-8.0-4479A1) ![Redis](https://img.shields.io/badge/Redis-7-DC382D) ![RocketMQ](https://img.shields.io/badge/RocketMQ-5.3.4-D77310) ![Flyway](https://img.shields.io/badge/Flyway-migrations-CC0200) ![Docker](https://img.shields.io/badge/Docker%20Compose-local-2496ED)

## 1. Project Overview｜项目概述

LedgerFlow 是在本人独立开发的 [CoreLedger](https://github.com/Toy-Chang/Core-Ledger) 基础上完成的架构演进项目。业务场景延续 CoreLedger 的商贸企业内部资金管理需求（CoreLedger 源于昆明聚彦祥商贸的内部资金管理场景）；LedgerFlow 是在此场景上的个人技术演进，**并未在该企业部署或使用**。

系统围绕以下业务闭环构建：

**用户 → 角色 → 账户 → 资金划转 → 交易记账 → 状态恢复 → 日终对账 → 差错处理 → 审计追踪**

- CoreLedger 的注册登录、JWT、RBAC、账户、出入账、流水、幂等、缓存和审计能力完整迁移到 Account Service。
- 新增 Transfer Service：账户间资金划转以划转单驱动，异步记账，状态机管理生命周期。
- 跨服务协作采用 Transactional Outbox + RocketMQ + 消费端持久化幂等；超时划转可回查、重发或转人工。
- 日终对账核对划转单与账务记账结果，并检查账务不变量；资金类差错只能通过冲正或人工关闭处理。

项目范围：企业内部账务。不对接真实银行清算网络、外部支付通道，不处理真实资金。项目为个人学习与展示项目，**未部署到生产环境**，不包含任何性能（TPS/QPS）或用户规模数据。

## 2. Highlights｜项目亮点

| # | 亮点 | 一句话说明 |
| --- | --- | --- |
| 1 | Maven 多模块 + 两个微服务 | 4 个模块：`common`、`messaging` 为公共库，`account-service`、`transfer-service` 为独立部署的服务 |
| 2 | 数据所有权 | 两个逻辑库、两个数据库用户，各自只授权自己的库；跨服务只走内部 API 与消息，不跨库访问 |
| 3 | 本地事务原子记账 | 转出、转入账户同属账务库：扣款 + 入账 + 两条流水 + 记账结果 + 结果事件在一个本地事务内完成 |
| 4 | 乐观锁 + 悲观锁 | 普通出入账（deposit / withdraw）沿用 CoreLedger 的 `@Version` 乐观锁；划转记账用 `SELECT ... FOR UPDATE` 并按账户 id 升序加锁 |
| 5 | 请求幂等 | Redis `SETNX` 快速拦截 + `UNIQUE(initiator_user_id, request_id)` 兜底；重放返回同一划转单，参数不同返回 409 |
| 6 | 消费幂等 | `message_consume_log(consumer_group, event_id)` 与业务数据同事务；账务侧再以 `transfer_no` 唯一键兜底 |
| 7 | Transactional Outbox | 业务数据与事件同事务落库；`FOR UPDATE SKIP LOCKED` 领取，`SEND_OK` 才标记已发送，失败指数退避 |
| 8 | 交易状态机 | `PENDING → SUCCEEDED / FAILED / MANUAL_REVIEW`，条件更新（CAS）+ 状态历史，终态不可回退 |
| 9 | 重试与业务死信 | `RECONSUME_LATER` 重试，超过次数写入业务死信表并确认，管理员可重投或忽略 |
| 10 | 超时恢复与取消防护 | 先回查账务结果，再重发命令，耗尽转人工；人工取消先在账务侧写入"栅栏"记录 |
| 11 | 日终对账 | 订单 vs 记账结果 + 账务完整性检查，7 类差错，重跑去重，安全情况自动同步状态 |
| 12 | 差错补偿 | 不直接改余额；冲正生成反向流水，每笔划转只能冲正一次；所有处理记录操作人与备注 |
| 13 | 安全与审计 | JWT + RBAC + 内部令牌；CoreLedger `@Audit` 切面；冲正写审计日志；Trace ID 贯穿 HTTP 与 MQ |
| 14 | 可观测与工程化 | Actuator、Micrometer 业务指标、Prometheus；Flyway；Docker Compose；单元测试 + Testcontainers + E2E + k6 脚本 |

## 3. Architecture｜架构设计

```mermaid
flowchart LR
    Client["Client / Swagger UI"]
    subgraph AS["Account Service :8081"]
        A["Auth / Account / Admin API<br/>TransferPostingService<br/>Internal API /internal/v1"]
    end
    subgraph TS["Transfer Service :8082"]
        T["Transfer API<br/>TransferStateMachine<br/>Recovery / Reconciliation"]
    end
    Client -->|"JWT"| A
    Client -->|"JWT"| T
    T -->|"command: ledgerflow-transfer-command"| MQ[("RocketMQ")]
    MQ --> A
    A -->|"result: ledgerflow-transfer-result"| MQ
    MQ --> T
    T -->|"RestClient + X-Internal-Token<br/>query-back / recon data / reversal / cancel"| A
    A --> ADB[("MySQL<br/>ledgerflow_account")]
    T --> TDB[("MySQL<br/>ledgerflow_transfer")]
    A --> R[("Redis")]
    T --> R
```

两个服务都依赖两个公共 Maven 模块（编译期库，不单独部署）：

| 模块 | 类型 | 职责 |
| --- | --- | --- |
| `ledgerflow-common` | 公共库 | `ApiResponse`、`ErrorCode`、`BusinessException`、`GlobalExceptionHandler`、`TraceIdFilter`、JWT 组件、事件契约（`TransferCommandEvent` / `TransferResultEvent`）、内部 API DTO、`Money` |
| `ledgerflow-messaging` | 公共库 | `OutboxService`、`OutboxRelay`、`RocketMqMessagePublisher`、`IdempotentMessageProcessor`、`ReliableMessageListener`、`DeadLetterService`、`MessagingAdminController` |
| `ledgerflow-account-service` | 服务 | CoreLedger 全部业务；`TransferPostingService`（记账 / 拒绝 / 冲正 / 取消）；`InternalLedgerController`；`LedgerIntegrityService` |
| `ledgerflow-transfer-service` | 服务 | `TransferService`、`TransferStateMachine`、`TransferResultHandler`、`TransferRecoveryService`、`AccountLedgerClient`、`reconciliation` 包 |

`messaging` 中的 outbox、消费日志、死信表映射与业务无关；表由各服务的 Flyway 脚本在**各自的库**中创建，两服务不共享任何表。

一次划转的调用链：

```mermaid
sequenceDiagram
    participant C as Client
    participant T as Transfer Service
    participant TDB as ledgerflow_transfer
    participant MQ as RocketMQ
    participant A as Account Service
    participant ADB as ledgerflow_account
    C->>T: POST /api/v1/transfers (JWT, requestId)
    T->>T: Redis SETNX idempotency:transfer:{userId}:{requestId}
    T->>TDB: TX{ transfer_orders(PENDING) + history + outbox(TransferRequested) }
    T-->>C: 202 transferNo, PENDING
    T->>MQ: OutboxRelay send, mark SENT on SEND_OK
    MQ->>A: TransferCommandHandler
    A->>ADB: TX{ consume_log + lock accounts + balances + 2 entries + transfer_postings + outbox(result) }
    A->>MQ: OutboxRelay send TransferPosted / TransferRejected
    MQ->>T: TransferResultHandler
    T->>TDB: TX{ consume_log + CAS status + history }
    C->>T: GET /api/v1/transfers/{transferNo}
    T-->>C: SUCCEEDED / FAILED
```

划转单状态机（`TransferStatus`）：

```mermaid
stateDiagram-v2
    [*] --> PENDING: create
    PENDING --> SUCCEEDED: ledger POSTED
    PENDING --> FAILED: ledger REJECTED
    PENDING --> MANUAL_REVIEW: no posting after max dispatches
    MANUAL_REVIEW --> SUCCEEDED: recheck finds POSTED
    MANUAL_REVIEW --> FAILED: recheck REJECTED or operator cancel
    SUCCEEDED --> [*]
    FAILED --> [*]
```

## 4. Core Design｜核心技术设计

> 格式：**业务场景 → 技术机制 → 设计价值**，必要时补充取舍与边界。代码片段摘自仓库，省略部分用 `...` 标注。

### 4.1 本地事务与资金记账一致性

- **场景**：一笔划转要同时扣转出账户、加转入账户，并留下两条流水；任何一步单独成功都会造成账实不符。
- **机制**：两个账户都属于 Account Service 的同一个库。`TransferPostingService.post` 在消费事务中依次完成：重复检查 → 按 id 升序锁定两个账户 → 校验归属 / 状态 / 余额 → 更新两个余额 → 插入 `TRANSFER_OUT`、`TRANSFER_IN` 两条流水（`biz_no = transferNo`）→ 插入 `transfer_postings` → 结果事件写入 outbox。业务拒绝（余额不足、账户停用、非本人账户）同样在事务内写入 `REJECTED` 记账与结果事件，不重试。
- **价值**：资金动作只在一个本地事务里发生，原子性由 InnoDB 保证；跨服务部分只需要传递"结果"，不需要分布式事务。`accounts` 表上的 `CHECK (balance >= 0)` 是应用校验之外的最后防线。
- **取舍**：没有把扣款和入账拆成两个服务的两步操作（也没有引入 Seata / TCC）。同一数据所有者内能用本地事务解决的问题，拆开只会增加失败模式。

### 4.2 乐观锁与悲观锁并发控制

- **场景**：普通出入账（`deposit` / `withdraw`）来自用户 HTTP 请求，冲突时可以让客户端重试；划转记账发生在 MQ 消费端，冲突只能整条消息重投。因此两者采用不同的锁：**普通出入账用乐观锁，划转记账用悲观锁**。
- **机制**：
  - 普通出入账（乐观锁）保留 CoreLedger 实现：`Account.version` + `OptimisticLockerInnerInterceptor`，`updateById` 影响行数为 0 返回 `409 OPTIMISTIC_LOCK_CONFLICT`。
  - 划转记账（悲观锁）使用 `AccountMapper.selectForUpdate`，并**按账户 id 升序**加锁，使 A→B 与 B→A 并发时按相同顺序申请锁，降低这类交叉划转的死锁风险。

```java
// Lock both rows in ascending id order: A->B and B->A running concurrently cannot deadlock.
long first = Math.min(command.fromAccountId(), command.toAccountId());
long second = Math.max(command.fromAccountId(), command.toAccountId());
Account a1 = accountMapper.selectForUpdate(first);
Account a2 = accountMapper.selectForUpdate(second);
...
// Re-check after acquiring the locks: a concurrent command for the same transfer may have committed while
// this one waited. The unique key on transfer_no stays as the final guard.
existing = postingMapper.selectByTransferNo(command.transferNo());
```

- **价值**：消费端热点账户在短事务内排队，减少重试风暴；两种锁可作用于同一行：划转更新同样递增 `version`，并发的出入账会因版本不符被拒绝，而不是静默覆盖划转结果。
- **边界**：固定加锁顺序只覆盖"同一事务锁两个账户"这一场景，不代表系统不会发生死锁（例如与其他加锁顺序的事务或间隙锁交互）。InnoDB 检测到死锁时回滚其中一个事务，消费端将其作为技术失败重试。代码注释中的 "cannot deadlock" 仅指 A→B / B→A 交叉的情形。

### 4.3 请求幂等与消费端幂等

- **场景**：客户端重试、消息重复投递、恢复任务重新下发都会让同一笔业务被处理多次。
- **机制**：不同层的标识各司其职：

| 标识 | 产生方 | 作用 | 兜底约束 |
| --- | --- | --- | --- |
| 业务 `requestId`（出入账） | 客户端 | 出入账防重复 | Redis `idempotency:transaction:{accountId}:{requestId}` + `UK(account_id, request_id)` |
| 业务 `requestId`（划转） | 客户端 | 同一用户同一请求只建一张划转单 | Redis `idempotency:transfer:{userId}:{requestId}` + `UK(initiator_user_id, request_id)` |
| `transferNo` | Transfer Service | 业务操作标识，账务侧按它去重 | `transfer_postings UK(transfer_no)` |
| `eventId` | 生产方 outbox | 单条消息标识（重发会换新 eventId） | `message_consume_log UK(consumer_group, event_id)` |
| Trace ID（`X-Request-Id`） | 客户端传入，缺省由 `TraceIdFilter` 生成 | 日志、响应、审计、消息属性串联 | 无，不参与幂等 |

消费端在一个事务内先写消费日志、再执行业务（`IdempotentMessageProcessor`）：

```java
try {
    consumeLogMapper.insert(entry);
} catch (DuplicateKeyException duplicate) {
    return false;
}
try {
    handler.handle(payload);
} ...
```

- **价值**：同一 eventId 的并发投递在唯一键上排队，后到者看到重复后跳过；恢复任务的重新下发换了 eventId，但"加锁后再次检查已有记账"与 `transfer_no` 唯一键共同阻止二次记账。
- **Redis 降级**：划转建单时 Redis 不可用会记录告警并直接依赖数据库唯一键，不拒绝请求。

### 4.4 Transactional Outbox 与 RocketMQ

- **场景**：划转单写入 Transfer 库后必须通知 Account Service；"先提交数据库再发消息"会在两步之间丢消息，"先发消息再提交"会在回滚时发出虚假消息。
- **机制**：`OutboxService.enqueue` 声明 `@Transactional(propagation = MANDATORY)`，只能在业务事务内调用，事件与业务数据一起提交。`OutboxRelay` 每 200ms 轮询：

```java
@Select("SELECT * FROM outbox_events WHERE status = 'NEW' AND next_attempt_at <= #{now} "
        + "ORDER BY id LIMIT #{limit} FOR UPDATE SKIP LOCKED")
List<OutboxEvent> lockDueEvents(@Param("now") LocalDateTime now, @Param("limit") int limit);
```

  `RocketMqMessagePublisher` 同步发送，只有 `SendStatus.SEND_OK` 才算成功；失败时 `attempts + 1`，按 1、2、4、8… 秒退避（上限 60 秒），达到 10 次标记 `FAILED`。一批中遇到首个失败即停止，避免 broker 故障时长时间持有行锁。Broker 配置 `flushDiskType = SYNC_FLUSH`。
- **异常处理**：

| 情况 | 结果 |
| --- | --- |
| 数据库已提交，消息未发送（含服务宕机） | 行仍为 `NEW`，重启后 relay 继续发送 |
| 消息已发送，`SENT` 状态未写入 | 下次再次发送，消费端按 eventId 去重 |
| 发送持续失败 | `FAILED`，管理员 `POST /api/v1/admin/messaging/outbox/{id}/retry` 重置为 `NEW` |

- **价值**：业务数据与待发送事件原子持久化，未发送或发送失败的事件可在重启后继续投递，也可在表中查询、审计和重投。投递语义为 at-least-once，但有边界：自动重试达到 10 次后事件标记为 `FAILED` 并停止自动发送，需要管理员排查后重置；消费端同样在重试耗尽后转入业务死信，需要人工处理。
- **取舍**：未使用 RocketMQ 事务消息。事务消息需要生产方实现回查逻辑，回查可以依据业务表本身（例如划转单是否存在）或本地事务记录，不一定需要独立状态表；它的投递时机由 broker 驱动。Outbox 把待发送事件显式落表，可直接在测试中断言、可人工重投；代价是轮询带来的延迟和对数据库的周期查询。

### 4.5 跨服务最终一致性与交易状态机

- **场景**：划转单（Transfer 库）与记账结果（Account 库）属于不同服务，结果消息可能重复、迟到或与已知状态矛盾。
- **机制**：所有状态变化都经过 `TransferStateMachine.transit`：先读取当前状态并校验 `canTransitTo`，再用当前状态做条件更新，成功后在同一事务写 `transfer_status_history`：

```java
int updated = orderMapper.compareAndSetStatus(transferNo, current.name(), target.name(), failCode,
        failReason, target.isTerminal() ? now : null, now);
if (updated == 1) {
    TransferStatusHistory history = new TransferStatusHistory();
    ...
    historyMapper.insert(history);
```

```sql
UPDATE transfer_orders SET status = #{to}, ... , version = version + 1
WHERE transfer_no = #{transferNo} AND status = #{from}
```

- **价值**：`SUCCEEDED`、`FAILED` 为终态，条件更新会拒绝迟到或重复结果对终态的修改；与当前终态矛盾的结果不会被应用，只记录错误日志和 `ledgerflow.transfers.result.conflicts` 指标，并由对账登记为差错。
- **一致性边界**：订单与账务之间是最终一致；建单接口返回 `202 PENDING`，客户端通过查询接口获取最终状态。

### 4.6 消息重试、业务死信与人工重投

- **场景**：消费端出现技术异常（数据库不可用、数据无法解析）时需要重试，但不能无限重试，也不能让失败消息悄悄消失。
- **机制**：`ReliableMessageListener` 捕获异常后返回 `RECONSUME_LATER`；当 `reconsumeTimes >= maxRetries`（默认 3）仍失败时，`DeadLetterService` 以 `REQUIRES_NEW` 事务写入 `dead_letter_messages` 并确认消息。
- **业务死信 vs RocketMQ 原生 DLQ**：项目实际使用的是业务死信表。消费者的 broker 级 `maxReconsumeTimes` 设置为业务上限 + 3，只有当死信表本身写入失败（例如数据库持续不可用）时，消息才会继续由 broker 重投并最终进入 RocketMQ 原生 `%DLQ%` 主题；项目没有消费 `%DLQ%` 主题的代码。
- **人工处理**：`GET /api/v1/admin/messaging/dead-letters` 查询；`/redrive` 以原 eventId 重新发送到原主题（失败的消费已回滚，消费日志中没有该 eventId）；`/ignore` 需填写备注。重投后再次失败会把记录重新打开为 `NEW`。
- **价值**：失败消息可查询、可追溯、可重投；业务侧划转单仍为 `PENDING`，由恢复任务继续推进。

### 4.7 超时恢复与人工取消

- **场景**：命令消息可能进入死信、Account Service 可能长时间不可用，划转单会一直停在 `PENDING`。
- **机制**：`TransferRecoveryService` 每 30 秒扫描 60 秒未更新的 `PENDING` 订单（`idx_orders_status_updated`）：
  1. **先回查**：`GET /internal/v1/postings/{transferNo}`，有记账结果就直接回写状态。
  2. **再重发**：无记账且 `dispatch_count < max-dispatch`（默认 3）时，以 `dispatch_count` 做 CAS 后写入新的命令事件。
  3. **转人工**：下发次数耗尽转 `MANUAL_REVIEW`。
  4. Account Service 不可达（`DEPENDENCY_UNAVAILABLE`）时本轮停止，不改任何状态。

```java
if (order.getDispatchCount() < properties.recovery().maxDispatch()) {
    Boolean claimed = transactionTemplate.execute(status -> {
        // CAS on dispatch_count: two recovery instances cannot both re-dispatch the same round.
        if (orderMapper.claimRedispatch(order.getTransferNo(), order.getDispatchCount(), LocalDateTime.now()) != 1) {
            return false;
        }
        transferService.enqueueCommand(order);
        return true;
    });
```

- **人工取消的"栅栏"**：`POST /api/v1/admin/transfers/{transferNo}/cancel` 不直接把订单改为 `FAILED`，而是先调用 Account 的 `/cancellation`，在账务侧写入 `REJECTED`（`reject_code = CANCELLED`）记账；之后到达的命令在记账前会查到已有记账并直接返回，从而阻止该划转再次移动资金。如果取消时发现划转已被记账，则按实际记账结果回写。

```java
public TransferPosting cancel(TransferCommandEvent command) {
    TransferPosting existing = postingMapper.selectByTransferNo(command.transferNo());
    if (existing != null) {
        return existing;
    }
    return reject(command, "CANCELLED", "cancelled by operator after recovery was exhausted");
}
```

- **价值**：不对未知状态做猜测；避免"订单已失败但迟到命令仍记账"。

### 4.8 日终对账与差错识别

- **场景**：即使每个环节都做了幂等和重试，仍需要独立的核对手段发现漏记、错记和状态不一致。
- **机制**：`ReconciliationService` 每天 01:30（`Asia/Shanghai`）对前一业务日执行，也可由管理员手动触发；Redis 锁防止同一日期并发运行。流程：keyset 分页加载当日划转单 → 通过内部 API 分页拉取当日记账结果 → 调用账务完整性检查 → 纯函数 `ReconciliationComparator` 比对 → 登记差错 → 自动处理可安全处理的差错。

| 订单 \ 记账 | 无记账 | POSTED | REJECTED | REVERSED |
| --- | --- | --- | --- | --- |
| SUCCEEDED | `MISSING_POSTING` | 一致 | `STATUS_MISMATCH` | `STATUS_MISMATCH` |
| FAILED | `STATUS_MISMATCH` | `STATUS_MISMATCH`（可冲正） | 一致 | 一致（已冲正） |
| PENDING / MANUAL_REVIEW | `MISSING_POSTING` | 自动同步为 SUCCEEDED | 自动同步为 FAILED | `STATUS_MISMATCH` |
| 无订单 | — | `POSTING_WITHOUT_ORDER`（可冲正） | `POSTING_WITHOUT_ORDER` | `POSTING_WITHOUT_ORDER` |

另外：金额不同为 `AMOUNT_MISMATCH`，账户不同为 `ACCOUNT_MISMATCH`；账务完整性检查（`LedgerIntegrityMapper`）产生 `LEDGER_IMBALANCE`（余额 ≠ 流水净额、最后一条流水 `balance_after` ≠ 余额、流水不成对、全局转出 ≠ 转入）和 `DUPLICATE_POSTING`（同一划转多于一条转出或转入）。

- **重跑安全**：差错按 `UK(recon_date, type, ref_key)` 登记，重跑不重复；上次 `OPEN` 而本次未出现的差错关闭为 `AUTO_CLEARED`。
- **价值**：自动处理只限于"账务已有最终答案、订单尚未终态"的情况，不涉及资金移动；其余全部留给人工。

### 4.9 差错补偿与交易冲正

- **场景**：订单失败但账务已记账，或账务存在无订单的记账，需要把资金退回。
- **机制**：`POST /api/v1/admin/reconciliation/discrepancies/{id}/resolve` 支持三种动作：

| 动作 | 允许的差错 | 效果 |
| --- | --- | --- |
| `SYNC_STATUS` | `STATUS_MISMATCH`、`MISSING_POSTING` | 实时回查账务，把非终态订单同步为最终结果 |
| `REVERSE_POSTING` | `STATUS_MISMATCH`、`POSTING_WITHOUT_ORDER`（订单不存在或为 FAILED） | 调用 `/internal/v1/postings/{no}/reversal`：原转入账户 `REVERSAL_OUT`、原转出账户 `REVERSAL_IN` |
| `CLOSE` | 任意 | 必须填写备注，记为 `MANUAL_CLOSED` |

- **防重复冲正**：冲正 `requestId = RECON-{差错id}`；账务侧对 `transfer_postings` 行加锁，只有 `POSTED` 可冲正，已 `REVERSED` 且 requestId 相同时直接返回原结果；冲正流水 `request_id = 'REV:' + transferNo`，受 `UK(account_id, request_id)` 约束；差错行 `@Version` 保证两名管理员同时处理时只有一人成功。原转入账户余额不足时拒绝冲正，不会把余额改成负数。
- **审计**：冲正在 `audit_logs` 写入 `TRANSFER_REVERSAL` 记录；差错行记录 `handled_by`、`handled_at`、`resolution`、`note`。

### 4.10 Redis 缓存与数据库一致性

- **场景**：账户详情读多写少；余额变更后不能长期返回旧值。
- **机制**：`GET /api/v1/accounts/{id}` 沿用 CoreLedger 的 Cache Aside：读 `cache:account:{id}`，未命中查库回写（TTL 300s），不存在的账户写 `__NULL__`（TTL 60s）防穿透。LedgerFlow 把"删除缓存"移到**事务提交之后**：出入账通过 `TransactionSynchronization.afterCompletion`，划转记账通过 `afterCommit` 同时删除两个账户的缓存。
- **价值**：避免了 CoreLedger "提交前删除缓存"带来的旧值回填窗口，降低缓存不一致风险。但不能消除所有场景：例如读请求在提交前读到旧值、在删除缓存之后才写回缓存，旧值仍会保留到 TTL 过期（默认 300s）。余额计算始终读数据库并持行锁，缓存只影响查询接口。
- **取舍**：提交后删除缓存失败只记录日志，靠 TTL 兜底，不会让已提交的记账失败。

### 4.11 JWT / RBAC 与内部服务认证

- **机制**：
  - Account Service 登录签发 HS256 JWT（claims：`userId`、`roles`）；两个服务共用 `ledgerflow-common` 中的 `JwtTokenProvider` 与 `JwtAuthenticationFilter`，使用同一个 `JWT_SECRET` 验签。Transfer Service 排除了 `UserDetailsServiceAutoConfiguration`，只做验签。
  - URL 级 RBAC：两个服务的 `/api/v1/admin/**` 均要求 `ROLE_ADMIN`。数据级权限：普通用户只能看到自己的账户和划转单；划转的转出账户归属由 Account Service 记账时按事件中的 `initiatorUserId` 校验。
  - 内部接口 `/internal/**` 由 `InternalTokenFilter` 校验 `X-Internal-Token`（`MessageDigest.isEqual` 常量时间比较），通过后授予 `ROLE_INTERNAL`。用户 JWT 不可能带有该角色，因此只带 JWT 访问内部接口返回 403。
- **价值**：外部用户与服务调用使用两套凭证；内部令牌长度不足 16 字符时服务启动失败。

### 4.12 审计日志、Trace ID 与可观测性

- **审计**：CoreLedger 的 `@Audit` + `AuditAspect` 保留在 Account Service（注册、登录、创建账户、出入账、管理端查询），冲正单独写审计日志；Transfer Service 的状态变化记录在 `transfer_status_history`（含 `trace_id`），差错处理记录在差错表。
- **Trace ID**：`TraceIdFilter` 读取或生成 `X-Request-Id` 并放入 MDC；outbox 保存当前 traceId，发送时写入消息属性 `traceId`，消费端恢复到 MDC；`AccountLedgerClient` 调用内部接口时透传请求头。一笔划转在两个服务中的日志可以用同一个 ID 串起来。
- **指标**（`/actuator/prometheus`）：`ledgerflow.outbox.pending`、`ledgerflow.outbox.published`、`ledgerflow.outbox.publish.failures`、`ledgerflow.outbox.exhausted`、`ledgerflow.messages.consumed{group,outcome}`、`ledgerflow.postings{result}`、`ledgerflow.transfers.transitions{to}`、`ledgerflow.transfers.result.conflicts`。

### 4.13 相较 CoreLedger 的技术演进与问题修复

| 方面 | CoreLedger | LedgerFlow |
| --- | --- | --- |
| 架构 | 单体单模块 | Maven 多模块，两个服务 + 两个公共库，两个独立库 |
| 资金操作 | 单账户出入账 | 新增跨账户划转、冲正、取消栅栏 |
| 一致性 | 单库 `@Transactional` | 单库本地事务 + 跨服务 Outbox / MQ 最终一致 |
| 金额校验 | `setScale(2)` 遇到 3 位小数抛 `ArithmeticException`，返回 500 | `Money.normalizePositive` 返回 400；DTO 增加 `@Digits(integer = 17, fraction = 2)` |
| 唯一键冲突 | `DuplicateKeyException` 落入通用异常，返回 500 | 映射为 `409 DUPLICATE_REQUEST` |
| 缓存 | 事务提交前删除 | 事务提交后删除；提交失败时释放幂等 key |
| 异常处理 | JSON 格式错误、未知路径返回 500 | 分别返回 400、404 |
| 管理端 | 用户列表角色为空、分页无排序 | 按页加载角色；按 id 排序 |
| 数据库约束 | 无余额 CHECK | `CHECK (balance >= 0)`、划转单 `CHECK (amount > 0)` 与 `CHECK (from_account_id <> to_account_id)` |
| 工程化 | 8 个单元测试 | 33 个单元测试；Testcontainers、E2E、k6 脚本与 CI 工作流已编写（未运行） |

## 5. Database Design｜数据库设计

一个 MySQL 8 实例承载两个逻辑库，`deploy/mysql/init/01-databases.sh` 为每个服务创建独立用户并只授权自己的库。跨库不建外键、不做 JOIN；Transfer Service 需要账务数据时调用 Account Service 内部接口。Schema 由各服务的 Flyway 脚本管理，启动时自动迁移。

| 库 | 迁移脚本 |
| --- | --- |
| `ledgerflow_account`（用户 `lf_account`） | `V1__init_schema.sql`、`V2__init_roles.sql`（CoreLedger 原样保留）、`V3__transfer_postings.sql`、`V4__messaging.sql` |
| `ledgerflow_transfer`（用户 `lf_transfer`） | `V1__transfer_orders.sql`、`V2__messaging.sql`、`V3__reconciliation.sql` |

**ledgerflow_account**

```mermaid
erDiagram
    users ||--o{ user_roles : has
    roles ||--o{ user_roles : grants
    users ||--o{ accounts : owns
    accounts ||--o{ account_transactions : records

    users {
        bigint id PK
        varchar username UK
        varchar email UK
        varchar password_hash
        varchar status
    }
    roles {
        bigint id PK
        varchar role_code UK
    }
    user_roles {
        bigint user_id PK,FK
        bigint role_id PK,FK
    }
    accounts {
        bigint id PK
        varchar account_no UK
        bigint user_id FK
        decimal balance
        varchar status
        int version
    }
    account_transactions {
        bigint id PK
        varchar transaction_no UK
        bigint account_id FK
        varchar transaction_type
        decimal amount
        decimal balance_before
        decimal balance_after
        varchar request_id
        varchar biz_no
    }
    transfer_postings {
        bigint id PK
        varchar transfer_no UK
        bigint from_account_id
        bigint to_account_id
        decimal amount
        bigint initiator_user_id
        date business_date
        varchar status
        varchar reject_code
        varchar reversal_request_id
    }
    audit_logs {
        bigint id PK
        bigint user_id
        varchar operation
        varchar request_id
        varchar result
    }
```

**ledgerflow_transfer**

```mermaid
erDiagram
    transfer_orders ||--o{ transfer_status_history : "transfer_no"
    recon_batches ||--o{ recon_discrepancies : "batch_id"

    transfer_orders {
        bigint id PK
        varchar transfer_no UK
        varchar request_id
        bigint initiator_user_id
        bigint from_account_id
        bigint to_account_id
        decimal amount
        varchar status
        int dispatch_count
        date business_date
        int version
    }
    transfer_status_history {
        bigint id PK
        varchar transfer_no
        varchar from_status
        varchar to_status
        varchar trace_id
    }
    recon_batches {
        bigint id PK
        date recon_date
        varchar status
        int matched_count
        int discrepancy_count
        int auto_resolved_count
    }
    recon_discrepancies {
        bigint id PK
        bigint batch_id
        date recon_date
        varchar type
        varchar ref_key
        varchar status
        varchar resolution
        varchar handled_by
        int version
    }
```

`transfer_postings` 的账户列、`transfer_orders` 的账户与用户列只是逻辑引用，不是外键。两个库都包含结构相同的消息表：`outbox_events`、`message_consume_log`、`dead_letter_messages`（图中省略）。

| 表 | 关键约束 / 索引 | 作用 |
| --- | --- | --- |
| `accounts` | `UK(account_no)`、`idx(user_id)`、`version`、**`CHECK (balance >= 0)`** | 账户唯一、乐观锁、余额非负 |
| `account_transactions` | `UK(transaction_no)`、**`UK(account_id, request_id)`**、`idx(biz_no)` | 出入账幂等；划转流水 `TRF:{no}`、冲正流水 `REV:{no}` 防重复 |
| `transfer_postings` | **`UK(transfer_no)`**、`idx(business_date, id)` | 每笔划转至多记账一次；对账按业务日期分页 |
| `transfer_orders` | **`UK(transfer_no)`**、**`UK(initiator_user_id, request_id)`**、`idx(status, updated_at)`、`idx(business_date, id)`、`CHECK (amount > 0)`、`CHECK (from_account_id <> to_account_id)` | 建单幂等、恢复扫描、对账加载 |
| `transfer_status_history` | `idx(transfer_no)` | 状态变化审计 |
| `recon_discrepancies` | **`UK(recon_date, type, ref_key)`**、`idx(status, recon_date)`、`version` | 重跑去重、并发处理保护 |
| `outbox_events` | `UK(event_id)`、`idx(status, next_attempt_at)` | 待发送事件领取 |
| `message_consume_log` | **`UK(consumer_group, event_id)`** | 消费幂等 |
| `dead_letter_messages` | `UK(consumer_group, event_id)`、`idx(status)` | 业务死信 |

设计要点：金额统一 `DECIMAL(19,2)` + `BigDecimal`，不使用浮点；新表时间列为 `DATETIME(3)`，服务以 UTC 运行；业务日期按 `Asia/Shanghai` 计算并单独存储，对账不受时区影响。完整说明见 [docs/DATABASE_DESIGN.md](docs/DATABASE_DESIGN.md)。

## 6. API Overview｜接口概览

统一响应 `ApiResponse{code, message, data, timestamp, requestId}`；分页参数 `page`（≥1）、`size`（1~100）。

| 服务 | 端口 | Swagger UI | OpenAPI |
| --- | --- | --- | --- |
| Account Service | 8081 | `http://localhost:8081/swagger-ui.html` | `/v3/api-docs` |
| Transfer Service | 8082 | `http://localhost:8082/swagger-ui.html` | `/v3/api-docs` |

| 服务 | 模块 | 方法与路径 | 权限 | 说明 |
| --- | --- | --- | --- | --- |
| Account | Auth | `POST /api/v1/auth/register` | 公开 | 注册，默认 `ROLE_USER` |
| Account | Auth | `POST /api/v1/auth/login` | 公开 | 登录，返回 Bearer JWT |
| Account | Auth | `GET /api/v1/users/me` | 登录用户 | 当前用户 |
| Account | Account | `POST /api/v1/accounts` | 登录用户 | 创建账户（初始余额 0） |
| Account | Account | `GET /api/v1/accounts` | 登录用户 | 分页；普通用户仅自己的 |
| Account | Account | `GET /api/v1/accounts/{id}` | 登录用户 | 账户详情（Cache Aside） |
| Account | Transaction | `POST /api/v1/accounts/{id}/deposit` | 登录用户 | 入账，`amount`、`requestId`、`remark` |
| Account | Transaction | `POST /api/v1/accounts/{id}/withdraw` | 登录用户 | 出账 |
| Account | Transaction | `GET /api/v1/accounts/{id}/transactions` | 登录用户 | 流水分页，可按 `transactionType`、`startTime`、`endTime` 过滤 |
| Account | Admin | `GET /api/v1/admin/users`、`/admin/accounts`、`/admin/audit-logs` | `ROLE_ADMIN` | 用户（含角色）、账户、审计日志 |
| Transfer | Transfer | `POST /api/v1/transfers` | 登录用户 | 创建划转：`fromAccountId`、`toAccountId`、`amount`、`requestId`、`remark`；新单 202，重放 200 |
| Transfer | Transfer | `GET /api/v1/transfers/{transferNo}` | 登录用户 | 查询划转（他人划转返回 404） |
| Transfer | Transfer | `GET /api/v1/transfers` | 登录用户 | 分页，可按 `status` 过滤；管理员看全部 |
| Transfer | Recovery | `POST /api/v1/admin/transfers/recovery` | `ROLE_ADMIN` | 立即执行一轮恢复 |
| Transfer | Recovery | `POST /api/v1/admin/transfers/{transferNo}/recheck` | `ROLE_ADMIN` | 回查账务并回写结果 |
| Transfer | Recovery | `POST /api/v1/admin/transfers/{transferNo}/cancel` | `ROLE_ADMIN` | 取消 `MANUAL_REVIEW` 划转（先写账务栅栏） |
| Transfer | Reconciliation | `POST /api/v1/admin/reconciliation/runs?date=` | `ROLE_ADMIN` | 对指定业务日期执行对账 |
| Transfer | Reconciliation | `GET /api/v1/admin/reconciliation/runs?date=` | `ROLE_ADMIN` | 对账批次 |
| Transfer | Reconciliation | `GET /api/v1/admin/reconciliation/discrepancies` | `ROLE_ADMIN` | 差错列表，可按 `date`、`status` 过滤 |
| Transfer | Reconciliation | `POST /api/v1/admin/reconciliation/discrepancies/{id}/resolve` | `ROLE_ADMIN` | `{"action":"SYNC_STATUS","note":"..."}`；action 也可为 `REVERSE_POSTING`、`CLOSE` |
| 两者 | Messaging | `GET /api/v1/admin/messaging/outbox?status=`、`POST .../outbox/{id}/retry` | `ROLE_ADMIN` | 查询 / 重置 `FAILED` 事件 |
| 两者 | Messaging | `GET /api/v1/admin/messaging/dead-letters`、`POST .../{id}/redrive`、`POST .../{id}/ignore` | `ROLE_ADMIN` | 业务死信查询、重投、忽略 |
| Account | Internal | `GET /internal/v1/postings/{transferNo}` | 内部令牌 | 回查记账结果 |
| Account | Internal | `GET /internal/v1/postings?businessDate=&afterId=&limit=` | 内部令牌 | 对账数据（keyset 分页） |
| Account | Internal | `GET /internal/v1/ledger/integrity` | 内部令牌 | 账务完整性检查 |
| Account | Internal | `POST /internal/v1/postings/{transferNo}/reversal` | 内部令牌 | 冲正 |
| Account | Internal | `POST /internal/v1/postings/{transferNo}/cancellation` | 内部令牌 | 取消栅栏 |
| 两者 | Ops | `GET /actuator/health`、`GET /actuator/prometheus` | 公开 | 健康检查、指标 |

业务错误码（节选）：`2003 INSUFFICIENT_BALANCE`、`2004 SAME_ACCOUNT_TRANSFER`、`3001 DUPLICATE_REQUEST`、`3002 OPTIMISTIC_LOCK_CONFLICT`、`4001 UNAUTHORIZED`、`4003 FORBIDDEN`、`6002 IDEMPOTENCY_KEY_REUSED`、`7002 DISCREPANCY_ALREADY_HANDLED`。

```bash
# 创建划转（fromAccountId 必须属于当前用户）
curl -X POST http://localhost:8082/api/v1/transfers \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"fromAccountId":1,"toAccountId":2,"amount":30.00,"requestId":"trf-demo-001","remark":"internal allocation"}'
# → HTTP 202, data.status = PENDING, data.transferNo = TF...
# 相同 requestId 再次提交 → HTTP 200，返回同一 transferNo；相同 requestId 但金额不同 → HTTP 409，code=6002

# 查询结果
curl http://localhost:8082/api/v1/transfers/$TRANSFER_NO -H "Authorization: Bearer $TOKEN"
# → data.status = SUCCEEDED / FAILED（failCode 例如 INSUFFICIENT_BALANCE）
```

## 7. Tech Stack｜技术栈

| 类别 | 技术 | 用途 |
| --- | --- | --- |
| Language / Framework | Java 17、Spring Boot 3.3.5、Spring MVC、Maven 多模块 | 两个服务 + 两个公共库 |
| Security | Spring Security 6、jjwt 0.12.6、BCrypt | JWT 认证、URL 级 RBAC、内部令牌过滤器 |
| Persistence | MyBatis-Plus 3.5.7、MySQL 8.0、Flyway | 分页 / 乐观锁插件、`FOR UPDATE` 与 `SKIP LOCKED` 自定义 SQL、版本化迁移 |
| Cache / Idempotency | Redis 7（`StringRedisTemplate`） | 出入账与建单的 `SETNX` 幂等、账户缓存、对账任务锁 |
| Messaging | RocketMQ 5.3.4（`rocketmq-client`） | 划转命令与结果；`DefaultMQPushConsumer` 并发消费与重试 |
| Service Call | Spring `RestClient`（JDK HttpClient） | Transfer → Account 内部接口，连接 1s / 读取 3s 超时 |
| AOP | Spring AOP | `@Audit` 审计切面 |
| Observability | Spring Boot Actuator、Micrometer、Prometheus | 健康检查、业务指标；Compose 可选 Prometheus |
| API Docs | springdoc-openapi 2.6.0 | Swagger UI |
| Testing | JUnit 5、Mockito、Spring Boot Test、Testcontainers 1.21.4、k6 | 单元测试、集成测试、压测脚本 |
| Build / Run | Docker（多阶段构建）、Docker Compose、GitHub Actions | 本地全栈、CI 工作流 |

**未引入的技术**：Spring Cloud Gateway、Nacos、Sentinel、OpenFeign、Seata、ShardingSphere。原因：只有两个服务且地址固定；服务间只有 Transfer → Account 的少量内部调用，`RestClient` + 超时足够；资金动作在单库本地事务内完成，不需要分布式事务框架；本地 8 GB 内存环境还需运行 MySQL、Redis、RocketMQ。详见 [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) 决策 D3、D4、D9。

## 8. Quick Start｜运行与部署

环境要求：Java 17、Maven 3.9+、Docker / Docker Compose。以下为项目提供的**本地**运行方式，不代表生产部署方案。

```bash
cp .env.example .env              # 替换全部 change_me 占位值
docker compose up -d --build      # mysql、redis、rocketmq-namesrv、rocketmq-broker、account-service、transfer-service
docker compose --profile observability up -d   # 可选：额外启动 Prometheus（:9090）
docker compose down               # 停止（加 -v 同时删除 MySQL 数据卷）
```

| 组件 | 地址 |
| --- | --- |
| Account Service | `http://localhost:8081`（Swagger：`/swagger-ui.html`） |
| Transfer Service | `http://localhost:8082`（Swagger：`/swagger-ui.html`） |
| MySQL / Redis | `localhost:3306` / `localhost:6379` |
| RocketMQ NameServer / Broker | `localhost:9876` / `localhost:10911` |
| Prometheus（可选） | `http://localhost:9090` |

`.env` 中的变量：

| 变量 | 说明 |
| --- | --- |
| `MYSQL_ROOT_PASSWORD` | MySQL root 密码 |
| `ACCOUNT_DB_PASSWORD` / `TRANSFER_DB_PASSWORD` | 两个服务各自的数据库用户密码 |
| `JWT_SECRET` | 两个服务共用的 HS256 密钥，至少 32 字节 |
| `INTERNAL_TOKEN` | `/internal/**` 服务间令牌，至少 16 字符 |

其他可配置项（见各服务 `application.yml`）：`RECOVERY_INTERVAL_MS`、`RECOVERY_STALE_SECONDS`、`RECOVERY_MAX_DISPATCH`、`RECON_CRON`、`CONSUMER_MAX_RETRIES`、`IDEMPOTENCY_TTL_SECONDS`、`ACCOUNT_CACHE_TTL_SECONDS` 等。

注意事项：

- `deploy/rocketmq/broker.conf` 中 `brokerIP1 = rocketmq-broker`，broker 向客户端通告的是 Compose 内部主机名，因此两个服务需在 Compose 网络内运行；如在宿主机直接运行服务，需要把 `brokerIP1` 改为 `127.0.0.1`。
- `autoCreateTopicEnable = true` 仅用于本地开发。
- 注册接口只授予 `ROLE_USER`，项目没有授予管理员的接口。调试管理端接口时，先在 `ledgerflow_account` 库中绑定角色，再**重新登录**获取新 JWT：

```sql
INSERT INTO user_roles (user_id, role_id)
SELECT u.id, r.id FROM users u, roles r
WHERE u.username = '<your-username>' AND r.role_code = 'ROLE_ADMIN';
```

## 9. Testing｜测试与验证

### 9.1 实际状态（2026-11-30）

| 测试项目 | 实际状态 |
| --- | --- |
| 四个 Maven 模块编译 | 已通过（JDK 17） |
| 单元测试 | 33 个，全部通过 |
| Testcontainers 集成测试 | 已编写并编译，**未执行** |
| E2E 脚本 `scripts/e2e.sh` | 已编写，**未执行** |
| k6 压测 `perf/transfer.js` | 已编写，**未执行**，没有性能数据 |
| GitHub Actions CI | 已配置，**未执行** |

CoreLedger README 中记录的 19 项手工运行检查属于 CoreLedger 历史版本，不计入 LedgerFlow 的验证结果。

### 9.2 单元测试（已执行）

| 测试类 | 用例数 | 覆盖内容 |
| --- | --- | --- |
| `AccountServiceImplTest` | 6 | CoreLedger 原有：创建账户、出入账、余额不足、重复 `requestId`、乐观锁冲突 |
| `AuthServiceImplTest` | 2 | CoreLedger 原有：注册、用户名重复 |
| `TransferPostingServiceTest` | 5 | 两条流水与结果事件、账户升序加锁、余额不足拒绝、非本人账户拒绝、重复命令无副作用 |
| `OutboxRelayTest` | 4 | 确认后标记 SENT、失败退避并停止本批、重试耗尽 FAILED、退避上限 |
| `ReliableMessageListenerTest` | 3 | 处理 / 重复确认、未达上限重试、达到上限写死信 |
| `MoneyTest` | 3 | 2 位小数规范化、拒绝 3 位小数 / 非正数 / 超上限 |
| `TransferStatusTest` | 3 | 状态机允许与禁止的迁移 |
| `ReconciliationComparatorTest` | 7 | 一致、漏记、无单记账、金额不符、可自动同步、需人工、完整性差错 |

### 9.3 集成与端到端测试（已编写，未执行）

| 测试 | 依赖 | 覆盖场景 |
| --- | --- | --- |
| `AccountApiIT` | MySQL + Redis（Testcontainers） | 出入账回归、重复 `requestId` 409、3 位小数 400、401 / 403、内部接口令牌 |
| `TransferPostingIT` | MySQL + Redis | 同一消息投递 3 次只记账一次、重新下发不重复记账、余额不足拒绝、事务回滚与业务死信、A↔B 交叉并发后余额守恒且完整性检查通过 |
| `TransferFlowIT` | MySQL + Redis，mock `AccountLedgerClient` | 建单幂等与参数冲突、非法参数、乱序结果、outbox 发送失败后重试、恢复任务回查 / 重发 / 转人工、对账自动同步与重跑去重 |
| `scripts/e2e.sh` | Compose 全栈（真实 RocketMQ） | 主流程、重复请求、余额不足、越权、Account Service 停机期间提交后恢复、对账 |
| `perf/transfer.js` | Compose 全栈 + k6 Docker 镜像 | 恒定并发提交划转，压测后调用完整性检查核对守恒 |

集成测试中 RocketMQ 被关闭，outbox 由测试用 `RecordingPublisher` 接收，消费通过直接调用监听器驱动；真实 RocketMQ 链路只在 E2E 脚本中覆盖。

### 9.4 运行方式

```bash
export JAVA_HOME=$(/usr/libexec/java_home -v 17)   # macOS 示例
mvn -B install -DskipITs      # 编译 + 单元测试
mvn -B verify                 # 单元 + Testcontainers 集成测试（需要 Docker）
docker compose up -d --build && ./scripts/e2e.sh   # 端到端（需要 curl、jq）
```

逐项状态与未覆盖场景见 [docs/TEST_REPORT.md](docs/TEST_REPORT.md)。

## 10. Interview Highlights｜面试要点

**Q1. 为什么把 CoreLedger 演进为微服务？**
划转单的生命周期（建单、状态、恢复、对账）与账户记账是两类职责，变化节奏不同。拆成 Transfer 与 Account 两个服务后，各自拥有数据库，账务数据只能由 Account Service 修改。代价是引入了跨服务一致性问题，LedgerFlow 用 outbox + MQ + 状态机 + 对账处理它。服务数量控制在两个，避免为拆而拆。

**Q2. 既然是微服务，为什么扣款和入账仍用本地事务？**
两个账户都属于 Account Service 的同一个库，本地事务就能保证原子性。分布式事务解决的是"多个数据所有者"的问题，这里不存在。跨服务的只有"划转单状态"与"记账结果"的同步，它们允许短暂不一致，用最终一致即可。

**Q3. 为什么选 Transactional Outbox？**
它把"写业务数据"和"写待发送事件"放在同一个数据库事务中，二者原子持久化：不会出现"回滚了却发出消息"，"已提交但消息未发出"的事件会留在表中由 relay 继续投递。数据库提交与 MQ 投递之间仍存在时间差，只是这段时间内事件不会丢失。`OutboxService.enqueue` 使用 `MANDATORY` 传播，代码上不可能在事务外写事件。

**Q4. Outbox 和 RocketMQ 事务消息有什么区别？**
事务消息先发半消息，执行本地事务后提交或回滚；状态不明时 broker 回查生产方，回查可依据业务表或本地事务记录判断，不一定需要独立状态表。Outbox 不依赖 MQ 特性，事件可查询、可重置、可在测试中断言；缺点是轮询带来延迟（本项目默认 200ms）和数据库查询压力。本项目未实现事务消息。

**Q5. 数据库提交后服务宕机怎么办？消息发送成功但状态没更新怎么办？**
前者：outbox 行仍为 `NEW`，服务重启后 relay 继续发送。后者：该行下一轮会被再次发送，消费端以 `UK(consumer_group, event_id)` 去重。这就是 at-least-once + 幂等消费。边界：发送重试 10 次仍失败时事件转为 `FAILED`，不再自动发送，需要人工重置；对应划转单停留在 `PENDING`，由恢复任务回查或重发。

**Q6. 如何处理重复投递和重复消费？**
两层：消费日志与业务数据同事务写入，同一 eventId 只处理一次；恢复任务重发的命令换了 eventId，但账务侧 `transfer_postings UK(transfer_no)` 和"加锁后再查一次已有记账"共同限制同一划转最多记账一次（该行为的并发集成测试已编写、未运行）。

**Q7. 为什么 Redis 幂等不能替代数据库唯一约束？**
Redis key 有 TTL，可能过期、可能故障，与数据库写入也不在一个事务里。Redis 负责低成本快速拦截；数据库唯一约束是持久、与业务数据同事务的最终防线。建单时 Redis 不可用会直接降级为只靠唯一约束。

**Q8. 为什么出入账用乐观锁、划转记账用悲观锁？**
普通出入账（乐观锁）是 HTTP 请求，冲突时返回 409，由客户端决定是否重试，乐观锁无需持锁等待。划转记账（悲观锁）在 MQ 消费端，冲突只能整条消息重投，热点账户上会形成重试风暴；短事务内 `FOR UPDATE` 排队更稳定。

**Q9. 并发划转如何减少死锁？**
`TransferPostingService` 总是按账户 id 升序加锁，A→B 与 B→A 申请锁的顺序一致，避免这两笔划转之间形成循环等待。这只降低特定场景的死锁风险，不能排除所有死锁；InnoDB 检测到死锁会回滚一个事务，消费端按技术失败重试。`TransferPostingIT` 中有交叉并发的测试用例（已编写，未运行）。

**Q10. 状态机如何处理乱序消息？**
状态更新是 `UPDATE ... WHERE transfer_no = ? AND status = 当前状态`，并先用 `canTransitTo` 校验目标状态。终态没有可达状态，所以迟到的 `REJECTED` 不能覆盖 `SUCCEEDED`；矛盾结果只记日志和指标，由对账登记为 `STATUS_MISMATCH`。

**Q11. 超时交易如何恢复？**
恢复任务先回查账务记账结果，有结果直接回写；没有才重发命令（`dispatch_count` CAS 防止多实例重复下发），耗尽后转 `MANUAL_REVIEW`。账务服务不可达时不改状态，因为此时无法区分"没记账"和"查不到"。

**Q12. 人工取消如何避免迟到消息继续记账？**
取消时先在账务侧写入 `REJECTED(CANCELLED)` 记账作为栅栏，再回写订单。之后到达的命令在加锁后会查到 `transfer_no` 已有记账并直接返回；并发情况下由 `UK(transfer_no)` 兜底。如果取消时发现已经记账，则以实际记账结果为准。

**Q13. 日终对账解决什么问题？**
它是独立于实时链路的核对：用订单与记账结果逐笔比对，发现漏记、无单记账、金额 / 账户不符、状态不一致；再用账务完整性检查验证"余额 = 流水净额""每笔划转一出一入且金额相等""全局转出 = 转入"。只有不涉及资金移动的差错会自动处理。

**Q14. 如何防止重复冲正？**
三层：账务侧对记账行加锁，只有 `POSTED` 可以冲正，已冲正且 requestId 相同则返回原结果；冲正流水 `request_id = 'REV:' + transferNo` 受 `UK(account_id, request_id)` 约束；差错行有 `@Version`，并发处理只有一个成功。

**Q15. 为什么没有引入 Seata 或 Spring Cloud Alibaba 全家桶？**
没有跨库的资金原子操作，Seata 解决不了实际问题。两个服务、固定地址、少量内部调用，不需要注册中心、网关和熔断组件；本地资源也有限。这些属于规模扩大后的可选方案，不在当前实现中。

**Q16. 如何验证资金一致性？**
设计上：单笔划转的资金守恒依赖本地事务，重复记账由唯一约束阻止，跨服务不一致由恢复任务和对账发现并处理。测试上：`TransferPostingServiceTest` 已验证记账逻辑分支；`TransferPostingIT` 的交叉并发用例断言最终余额与完整性检查结果，`perf/transfer.js` 设计为压测后调用完整性检查。这两项已编写但尚未运行，因此目前不能声称已在真实环境中验证。

**Q17. LedgerFlow 当前有哪些架构限制？**
outbox 轮询有延迟；完整性检查是全表聚合，只适合日终批处理；内部认证是共享令牌而非 mTLS；RocketMQ 为单 broker 本地部署；集成、端到端和压测尚未运行。见第 12 章。

## 11. Project Structure｜项目结构

```text
LedgerFlow
├── pom.xml                                   # 父 POM（4 个模块）
├── docker-compose.yml / Dockerfile / .env.example
├── deploy
│   ├── mysql/init/01-databases.sh            # 两个库、两个数据库用户
│   ├── rocketmq/broker.conf
│   └── prometheus/prometheus.yml
├── ledgerflow-common/src/main/java/com/ledgerflow/common
│   ├── api/            ApiResponse、ErrorCode
│   ├── exception/      BusinessException、GlobalExceptionHandler
│   ├── security/       JwtTokenProvider、JwtAuthenticationFilter、CurrentUser
│   ├── trace/          TraceIdFilter、TraceContext
│   ├── event/          TransferCommandEvent、TransferResultEvent、MessageTopics
│   ├── internal/       PostingView、LedgerIntegrityReport、ReversalRequest
│   └── util/           Money
├── ledgerflow-messaging/src/main/java/com/ledgerflow/messaging
│   ├── outbox/         OutboxService、OutboxRelay、RocketMqMessagePublisher
│   ├── consume/        IdempotentMessageProcessor、ReliableMessageListener、DeadLetterService、ManagedPushConsumer
│   ├── domain/ mapper/ outbox、消费日志、死信映射
│   └── admin/          MessagingAdminController
├── ledgerflow-account-service
│   ├── src/main/java/com/ledgerflow/account
│   │   ├── controller/   Auth / Account / Admin / InternalLedgerController
│   │   ├── service/      AccountServiceImpl、TransferPostingService、LedgerIntegrityService
│   │   ├── messaging/    TransferCommandHandler、AccountMessagingConfig
│   │   ├── security/     CustomUserDetailsService、InternalTokenFilter
│   │   ├── aspect/ annotation/   AuditAspect、@Audit
│   │   └── entity/ mapper/ dto/ enums/ config/
│   ├── src/main/resources/db/migration/   V1–V4
│   └── src/test/java/com/ledgerflow/account/   service/（单元测试）、it/（Testcontainers）
├── ledgerflow-transfer-service
│   ├── src/main/java/com/ledgerflow/transfer
│   │   ├── controller/     TransferController、AdminTransferController
│   │   ├── service/        TransferService、TransferStateMachine
│   │   ├── messaging/      TransferResultHandler、TransferMessagingConfig
│   │   ├── recovery/       TransferRecoveryService
│   │   ├── client/         AccountLedgerClient
│   │   ├── reconciliation/ ReconciliationService、ReconciliationComparator、DiscrepancyService
│   │   └── domain/ mapper/ dto/ config/
│   ├── src/main/resources/db/migration/   V1–V3
│   └── src/test/java/com/ledgerflow/transfer/  domain/、reconciliation/（单元测试）、it/（Testcontainers）
├── scripts/e2e.sh                            # Compose 全栈端到端
├── perf/transfer.js                          # k6 压测脚本
├── .github/workflows/ci.yml                  # mvn -B verify
└── docs                                      # 设计文档与 CoreLedger 归档
```

## 12. Known Limitations｜已知限制

- Testcontainers 集成测试、E2E、故障恢复和压测尚未实际运行；相关能力目前以源码和测试代码为依据。
- 部分场景没有自动化测试：同账户并发出入账的乐观锁冲突、账户停用的划转拒绝、管理端冲正、人工取消、死信重投。
- 单币种，金额固定 2 位小数。
- 内部接口使用共享令牌认证，没有 mTLS；JWT 中的角色变更需重新登录才生效。
- outbox 轮询（默认 200ms）带来投递延迟；命令积压时恢复任务可能重复下发（账务侧幂等，不会重复记账）。
- 账务完整性检查是全表聚合，适合日终批处理，不适合大数据量实时运行。
- RocketMQ 为单 NameServer + 单 Broker 的本地部署；broker 地址绑定 Compose 网络。
- 没有生产环境运行经历，没有性能数据。

## 13. Documentation｜项目文档

| 文档 | 内容 |
| --- | --- |
| [docs/BASELINE.md](docs/BASELINE.md) | CoreLedger 源码审查、构建与测试基线、已知问题 |
| [docs/REQUIREMENTS.md](docs/REQUIREMENTS.md) | 角色、功能需求、业务规则、非功能需求 |
| [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) | 模块边界、关键决策、异常场景、对账规则、API、指标 |
| [docs/CODE_REUSE.md](docs/CODE_REUSE.md) | CoreLedger 源码复用清单（KEEP / ADAPT / REFACTOR / NEW / ARCHIVE） |
| [docs/DATABASE_DESIGN.md](docs/DATABASE_DESIGN.md) | 数据所有权、表结构、约束、迁移策略 |
| [docs/IMPLEMENTATION_PLAN.md](docs/IMPLEMENTATION_PLAN.md) | 开发阶段与任务 |
| [docs/ACCEPTANCE_CRITERIA.md](docs/ACCEPTANCE_CRITERIA.md) | 功能、一致性、安全、工程化验收标准 |
| [docs/TEST_REPORT.md](docs/TEST_REPORT.md) | 测试执行状态 |
| [docs/archive/coreledger/](docs/archive/coreledger/) | CoreLedger 历史 README、架构文档、提交计划（原样保留） |
