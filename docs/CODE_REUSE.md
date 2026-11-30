# CODE_REUSE — CoreLedger 源码复用与迁移

包名从 `com.coreledger` 改为 `com.ledgerflow.{common|account|transfer}`。类的移动用 `git mv`，历史可追踪。

## 1. 复用清单

| 原文件 / 表 | 分类 | 去向与改动 |
|---|---|---|
| `common/api/ApiResponse` | KEEP | `ledgerflow-common`，仅改包名 |
| `common/exception/BusinessException` | KEEP | `ledgerflow-common` |
| `enums/ErrorCode` | ADAPT | `ledgerflow-common`；保留原有码值，新增划转、对账、内部调用相关码 |
| `common/exception/GlobalExceptionHandler` | ADAPT | `ledgerflow-common`；新增 `DuplicateKeyException`→409、JSON 解析/类型错误→400（修 B3、B5） |
| `common/filter/RequestIdFilter`、`common/util/RequestIdHolder` | ADAPT | `ledgerflow-common` 的 `TraceIdFilter` / `TraceContext`，增加 MQ 消息属性传递 |
| `security/JwtTokenProvider` | ADAPT | `ledgerflow-common`；配置改为通用 `ledgerflow.security.jwt.*` |
| `security/JwtAuthenticationFilter`、`CurrentUser`、`RestAuthenticationEntryPoint`、`RestAccessDeniedHandler` | KEEP | `ledgerflow-common`，两服务共用 |
| `security/CustomUserDetailsService` | KEEP | account-service（依赖用户表） |
| `config/SecurityConfig` | ADAPT | 每个服务一份；account 增加 `/internal/**` 内部令牌过滤器 |
| `config/MybatisPlusConfig`、`OpenApiConfig`、`PropertiesConfig` | KEEP / ADAPT | 每个服务一份，标题与属性类改名 |
| `config/CoreLedgerProperties` | ADAPT | 拆为 `ledgerflow.security.*`（common）和各服务自身属性 |
| `annotation/Audit`、`aspect/AuditAspect` | KEEP | account-service |
| `controller/AuthController`、`AdminController` | KEEP | account-service |
| `controller/AccountController` | KEEP | account-service |
| `service/impl/AuthServiceImpl` | KEEP | account-service |
| `service/impl/AdminServiceImpl` | ADAPT | 返回用户角色、分页排序（修 B6、B7） |
| `service/impl/AccountServiceImpl` | ADAPT | 金额规范化（修 B1）、缓存删除改到事务提交后（修 B4）；出入账逻辑与乐观锁保留 |
| `dto/**` | KEEP / ADAPT | `TransactionRequest` 增加 `@Digits(integer=17, fraction=2)`（修 B2） |
| `entity/**`、`mapper/**` | KEEP | account-service；`AccountTransaction` 增加 `bizNo` 字段 |
| `enums/TransactionType` | ADAPT | 增加 `TRANSFER_OUT`、`TRANSFER_IN`、`REVERSAL_OUT`、`REVERSAL_IN` |
| `common/util/AccountNumberGenerator`、`TransactionNoGenerator` | KEEP | account-service；账号前缀 `CL` 改 `LF` |
| `V1__init_schema.sql`、`V2__init_roles.sql` | KEEP | account-service 迁移目录，内容不改，保证已有库可平滑升级 |
| `AccountServiceImplTest`、`AuthServiceImplTest` | ADAPT | 迁入 account-service，适配构造参数，原有 8 个断言保留 |
| `Dockerfile`、`docker-compose.yml`、`.env.example` | REFACTOR | 多模块多服务；Compose 加入 RocketMQ 和两个服务 |
| `pom.xml` | REFACTOR | 变为父 POM + 3 个子模块 |
| `application.yml` | ADAPT | 每服务一份；删除空的 `application-dev.yml`（B8） |
| `README.md`、`ARCHITECTURE.md`、`COMMIT_PLAN.md`、`FILE_SAVE/*` | ARCHIVE | `docs/archive/coreledger/` |

## 2. 新增（NEW）

| 模块 | 内容 |
|---|---|
| common | `event/TransferCommandEvent`、`TransferResultEvent`、`MessageTopics`；`util/Money` |
| messaging | `OutboxEvent`/`OutboxService`/`OutboxRelay`、`ConsumeLogService`、`DeadLetterService`、`IdempotentMessageHandler`、RocketMQ 生产者与消费者配置 |
| account-service | `V3` 迁移；`TransferPosting` 实体与 `TransferPostingService`（锁序记账、拒绝、冲正）；`TransferCommandListener`；`InternalLedgerController`（回查、对账数据、完整性、冲正）；`InternalTokenFilter` |
| transfer-service | 划转单、状态机 `TransferStatus`、`TransferService`、`TransferController`；outbox relay、`TransferResultListener`；`TransferRecoveryJob`；`AccountLedgerClient`（RestClient）；`reconciliation` 包（对账任务、差错比对、处理）；管理端接口 |
| 工程化 | Testcontainers 集成测试、`scripts/e2e.sh` 端到端与故障脚本、`perf/transfer.js` k6 脚本、GitHub Actions 工作流 |

## 3. outbox 等基础设施代码的位置

outbox、消费日志、死信的逻辑在两个服务中完全相同，放在独立模块 `ledgerflow-messaging`（基础设施库），不放 `ledgerflow-common`。
该模块只含与业务无关的表映射和投递/消费框架。表由各服务自己的 Flyway 脚本在各自数据库中创建，两服务不共享任何一张表。
业务 Entity、Mapper、Service 仍然只在各自服务内。
