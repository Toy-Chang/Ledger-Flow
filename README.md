# LedgerFlow｜企业级分布式资金账务与结算系统

> Distributed Enterprise Ledger & Settlement System — Java 17 / Spring Boot 3 微服务，围绕**资金一致性**：本地事务记账、Transactional Outbox + RocketMQ 可靠消息、消费幂等、交易状态机、超时恢复、日终对账与差错处理。

![Java](https://img.shields.io/badge/Java-17-orange) ![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.3.5-6DB33F) ![MySQL](https://img.shields.io/badge/MySQL-8.0-4479A1) ![Redis](https://img.shields.io/badge/Redis-7-DC382D) ![RocketMQ](https://img.shields.io/badge/RocketMQ-5.3.4-D77310)

## 1. 项目背景

LedgerFlow 由本人此前独立开发的 [CoreLedger](https://github.com/Toy-Chang/Core-Ledger) 演进而来。CoreLedger 是单体服务，支持用户、账户、单账户出入账、幂等、缓存、JWT/RBAC 和审计。
LedgerFlow 保留这些能力（迁移到 Account Service），新增跨账户划转、异步记账、可靠消息、恢复和对账。CoreLedger 的源码复用清单见 [docs/CODE_REUSE.md](docs/CODE_REUSE.md)。

场景是商贸企业内部资金管理：只记录企业内部账务，不对接银行清算网络或外部支付通道。项目为个人学习与展示项目，未部署到生产环境，没有真实交易数据和性能数据。

## 2. 业务范围

| 能力 | 说明 |
|---|---|
| 用户与权限 | 注册、登录、JWT、`ROLE_USER` / `ROLE_ADMIN` |
| 账户 | 创建、查询（Cache Aside）、入账、出账、流水查询 |
| 划转 | 从本人账户转到任意内部账户；异步记账；状态 `PENDING → SUCCEEDED / FAILED / MANUAL_REVIEW` |
| 可靠消息 | Outbox 投递、失败退避重试、消费幂等、业务死信、人工重投 |
| 恢复 | 超时划转回查账务结果，未记账则重新下发，耗尽转人工；人工取消先写账务"栅栏" |
| 对账 | 按业务日期核对划转单与记账结果，加账务完整性检查；7 类差错；安全情况自动处理，资金类差错人工冲正或关闭 |
| 审计与观测 | CoreLedger 审计切面；状态变更历史；Trace ID 贯穿 HTTP 与 MQ；Prometheus 指标 |

## 3. 系统架构

```mermaid
flowchart LR
    C[Client] -->|JWT| T[Transfer Service :8082]
    C -->|JWT| A[Account Service :8081]
    T -->|outbox relay<br/>ledgerflow-transfer-command| MQ[(RocketMQ)]
    MQ --> A
    A -->|outbox relay<br/>ledgerflow-transfer-result| MQ
    MQ --> T
    T -->|/internal/** + X-Internal-Token<br/>回查 / 对账数据 / 冲正 / 取消| A
    T --> TDB[(ledgerflow_transfer)]
    A --> ADB[(ledgerflow_account)]
    T & A --> R[(Redis)]
```

| 模块 | 内容 |
|---|---|
| `ledgerflow-common` | `ApiResponse`、`ErrorCode`、`GlobalExceptionHandler`、`TraceIdFilter`、JWT 组件、事件契约、内部 API DTO、`Money` |
| `ledgerflow-messaging` | `OutboxService`、`OutboxRelay`、`RocketMqMessagePublisher`、`IdempotentMessageProcessor`、`ReliableMessageListener`、`DeadLetterService`、消息运维接口 |
| `ledgerflow-account-service` | CoreLedger 全部业务 + `TransferPostingService`（记账/拒绝/冲正/取消）+ 内部接口 + 账务完整性检查 |
| `ledgerflow-transfer-service` | 划转单、`TransferStateMachine`、`TransferRecoveryService`、`reconciliation` 包 |

两个服务各自拥有数据库和数据库用户，不跨库访问。详细设计见 [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)。

## 4. 技术栈

| 类别 | 技术 | 在项目中的用途 |
|---|---|---|
| 语言 / 框架 | Java 17、Spring Boot 3.3.5、Maven 多模块 | 两个服务 + 两个公共库 |
| 持久化 | MySQL 8、MyBatis-Plus 3.5.7、Flyway | 业务数据、乐观锁插件、`FOR UPDATE` / `SKIP LOCKED` 自定义 SQL、版本化迁移 |
| 缓存 / 幂等 | Redis 7 | 出入账与建单的 `SETNX` 幂等、账户缓存、对账任务锁 |
| 消息 | RocketMQ 5.3.4（`rocketmq-client`） | 划转命令与结果；`RECONSUME_LATER` 重试 |
| 安全 | Spring Security 6、jjwt 0.12.6 | 无状态 JWT、URL 级 RBAC、内部令牌 |
| 服务调用 | Spring `RestClient` | Transfer → Account 内部接口，连接/读取超时 |
| 观测 | Actuator、Micrometer、Prometheus | 健康检查、业务指标；Compose 可选 Prometheus |
| 文档 | springdoc-openapi 2.6.0 | 两个服务的 Swagger UI |
| 测试 | JUnit 5、Mockito、Testcontainers 1.21.4、k6 | 单元、集成、压测脚本 |
| 部署 | Docker、Docker Compose、GitHub Actions | 本地全栈、CI 工作流 |

未引入 Spring Cloud Gateway、Nacos、Sentinel、OpenFeign、Seata：只有两个服务、地址固定，服务间只有少量内部查询；理由见架构文档 D3、D4、D9。

## 5. 核心技术实现

### 5.1 划转记账：单库本地事务

转出和转入账户都在 Account 库，`TransferPostingService.post` 在一个事务内完成：按账户 id 升序 `SELECT ... FOR UPDATE` → 校验（归属、状态、余额）→ 两个账户余额更新 → `TRANSFER_OUT` / `TRANSFER_IN` 两条流水 → `transfer_postings` → 结果事件写入 outbox。
升序加锁避免 A→B 与 B→A 并发死锁；`accounts` 上的 `CHECK (balance >= 0)` 作为最后防线。出入账接口保留 CoreLedger 的乐观锁。

### 5.2 可靠消息与最终一致性

| 环节 | 实现 |
|---|---|
| 生产 | 业务数据与 `outbox_events` 同事务写入（`OutboxService.enqueue` 为 `MANDATORY` 传播） |
| 投递 | `OutboxRelay` 定时 `SELECT ... FOR UPDATE SKIP LOCKED` 领取，同步发送，`SEND_OK` 才标 `SENT`；失败指数退避（1s 起，上限 60s），10 次后 `FAILED`，可人工重置 |
| 消费幂等 | `message_consume_log(consumer_group, event_id)` 唯一键与业务数据同事务；账务侧另有 `transfer_postings.transfer_no` 唯一键 |
| 重试与死信 | 处理失败返回 `RECONSUME_LATER`；重投 3 次后仍失败则写入 `dead_letter_messages` 并确认；管理员可重投或忽略 |
| 乱序 | 订单状态只通过 `UPDATE ... WHERE status = 当前状态` 变更，终态不可回退；矛盾结果记日志和指标 |

### 5.3 超时恢复

`TransferRecoveryService` 每 30 秒扫描 60 秒未更新的 `PENDING` 订单：先回查 Account；有记账结果就回写；没有就重新下发（`dispatch_count` CAS，最多共 3 次）；仍没有则转 `MANUAL_REVIEW`。Account 不可达时本轮不改任何状态。
人工取消 `MANUAL_REVIEW` 订单时，先在 Account 侧写入 `REJECTED(CANCELLED)` 记账，之后到达的命令看到已有记账直接忽略，避免"订单失败但资金已划走"。

### 5.4 对账与差错处理

`ReconciliationService` 每天 01:30（Asia/Shanghai）对前一业务日执行，也可手动触发：拉取当日订单与记账结果（keyset 分页）、调用账务完整性检查、由纯函数 `ReconciliationComparator` 比对。
差错按 `(recon_date, type, ref_key)` 唯一登记，重跑不重复；已消失的差错自动关闭。可安全处理的情况（订单未终态而账务已有最终结果）自动同步状态；涉及资金的差错只允许管理员冲正（每笔划转只能冲正一次）或填写备注关闭，不直接修改余额。

### 5.5 沿用自 CoreLedger 并修复的问题

| 问题 | 修复 |
|---|---|
| 金额超过 2 位小数时 `setScale(2)` 抛异常返回 500 | `Money.normalizePositive` 校验后返回 400；DTO 增加 `@Digits` |
| 唯一键冲突返回 500 | `DuplicateKeyException` 映射为 409 `DUPLICATE_REQUEST` |
| 缓存删除在事务提交前 | 改为提交后删除；提交失败时释放幂等 key |
| JSON 格式错误、未知路径返回 500 | 映射为 400 / 404 |
| 管理端用户列表角色为空、分页无序 | 按页加载角色；按 id 排序 |

## 6. 数据库设计

| 库 | 表 |
|---|---|
| `ledgerflow_account` | CoreLedger 原 6 张表（V1/V2 未改）；V3：`transfer_postings`、`account_transactions.biz_no`、余额非负约束；V4：`outbox_events`、`message_consume_log`、`dead_letter_messages` |
| `ledgerflow_transfer` | V1：`transfer_orders`、`transfer_status_history`；V2：消息三表；V3：`recon_batches`、`recon_discrepancies` |

关键约束：`transfer_orders UK(initiator_user_id, request_id)`、`transfer_postings UK(transfer_no)`、`account_transactions UK(account_id, request_id)`（同时防重复记账和重复冲正）、`message_consume_log UK(consumer_group, event_id)`。详见 [docs/DATABASE_DESIGN.md](docs/DATABASE_DESIGN.md)。

## 7. 关键交易流程

```mermaid
sequenceDiagram
    participant C as Client
    participant T as Transfer
    participant MQ as RocketMQ
    participant A as Account
    C->>T: POST /api/v1/transfers {from,to,amount,requestId}
    T->>T: TX{ order PENDING + history + outbox(command) }
    T-->>C: 202 transferNo
    T->>MQ: relay command
    MQ->>A: consume
    A->>A: TX{ consume_log + 锁账户 + 余额 + 2 条流水 + posting + outbox(result) }
    A->>MQ: relay result
    MQ->>T: consume
    T->>T: TX{ consume_log + CAS 状态 + history }
    C->>T: GET /api/v1/transfers/{transferNo} → SUCCEEDED / FAILED
```

## 8. API

统一响应 `ApiResponse{code, message, data, timestamp, requestId}`。Swagger：`http://localhost:8081/swagger-ui.html`、`http://localhost:8082/swagger-ui.html`。

| 服务 | 接口 |
|---|---|
| Account | CoreLedger 原有：`/api/v1/auth/register`、`/auth/login`、`/users/me`、`/accounts`（创建/列表/详情/`deposit`/`withdraw`/`transactions`）、`/admin/users`、`/admin/accounts`、`/admin/audit-logs` |
| Account 内部 | `/internal/v1/postings/{no}`、`/internal/v1/postings?businessDate=`、`/internal/v1/ledger/integrity`、`/postings/{no}/reversal`、`/postings/{no}/cancellation` |
| Transfer | `POST /api/v1/transfers`、`GET /api/v1/transfers/{no}`、`GET /api/v1/transfers` |
| Transfer 管理 | `/api/v1/admin/transfers/recovery`、`/{no}/recheck`、`/{no}/cancel`；`/api/v1/admin/reconciliation/runs`、`/discrepancies`、`/discrepancies/{id}/resolve` |
| 两个服务 | `/api/v1/admin/messaging/outbox`、`/outbox/{id}/retry`、`/dead-letters`、`/dead-letters/{id}/redrive`、`/dead-letters/{id}/ignore` |

```bash
curl -X POST http://localhost:8082/api/v1/transfers \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"fromAccountId":1,"toAccountId":2,"amount":30.00,"requestId":"trf-001"}'
# 新单 HTTP 202；同一 requestId 再次提交返回同一 transferNo（HTTP 200）；参数不同返回 409 / 6002
```

## 9. 本地启动

环境：JDK 17、Maven 3.9+、Docker。

```bash
cp .env.example .env              # 替换所有 change_me
docker compose up -d --build      # MySQL、Redis、RocketMQ、两个服务
docker compose --profile observability up -d   # 可选：Prometheus :9090
```

- Compose 内 broker 对外地址为 `rocketmq-broker`（`deploy/rocketmq/broker.conf`），因此服务需在 Compose 内运行；在宿主机直接运行服务时需把 `brokerIP1` 改为 `127.0.0.1`。
- 管理员角色没有开放接口授予，需在 `ledgerflow_account.user_roles` 中插入后重新登录（`scripts/e2e.sh` 中有示例 SQL）。

## 10. 测试

```bash
export JAVA_HOME=$(/usr/libexec/java_home -v 17)   # macOS 示例
mvn -B install -DskipITs     # 编译 + 单元测试
mvn -B verify                # 再加 Testcontainers 集成测试（需要 Docker）
./scripts/e2e.sh             # Compose 全栈端到端（需要 curl、jq）
```

| 测试 | 状态 |
|---|---|
| 单元测试 8 个类 33 个用例（含 CoreLedger 原有 8 个） | 已执行，全部通过（2026-11-30） |
| Testcontainers 集成测试 `AccountApiIT`、`TransferPostingIT`、`TransferFlowIT` | 已编写并编译，**未运行** |
| `scripts/e2e.sh`（含 Account 停机恢复） | 已编写，**未运行** |
| k6 压测 `perf/transfer.js` | 已编写，**未运行**，没有性能数据 |

逐项说明见 [docs/TEST_REPORT.md](docs/TEST_REPORT.md)。

## 11. 已知限制

- 集成测试、端到端、压测、故障场景均未实际运行，相关能力以代码和测试源码为准，尚未验证。
- 单币种；金额统一 2 位小数。
- 内部接口用共享令牌认证，没有 mTLS；JWT 角色变更需重新登录。
- 账务完整性检查是全表聚合，适合日终批处理，不适合大数据量实时运行。
- outbox 采用轮询（默认 200ms），会带来相应的投递延迟。
- 恢复任务在命令积压时可能重复下发；账务侧按划转单号幂等，不会重复记账。
- RocketMQ 为单 namesrv + 单 broker，仅用于本地运行。

## 12. 文档

| 文档 | 内容 |
|---|---|
| [docs/BASELINE.md](docs/BASELINE.md) | CoreLedger 源码审查与基线 |
| [docs/REQUIREMENTS.md](docs/REQUIREMENTS.md) | 需求与业务规则 |
| [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) | 架构、决策、异常处理、对账规则、API、指标 |
| [docs/CODE_REUSE.md](docs/CODE_REUSE.md) | 源码复用清单 |
| [docs/DATABASE_DESIGN.md](docs/DATABASE_DESIGN.md) | 表结构与约束 |
| [docs/IMPLEMENTATION_PLAN.md](docs/IMPLEMENTATION_PLAN.md) | 开发计划 |
| [docs/ACCEPTANCE_CRITERIA.md](docs/ACCEPTANCE_CRITERIA.md) | 验收标准 |
| [docs/TEST_REPORT.md](docs/TEST_REPORT.md) | 测试执行状态 |
| `docs/archive/coreledger/` | CoreLedger 历史文档（原样保留） |
