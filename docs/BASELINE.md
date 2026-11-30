# BASELINE — CoreLedger 源码审查与基线

审查日期：2026-11-30。审查对象：`/Users/toychang/Downloads/LedgerFlow` 导入时的 CoreLedger 源码（Git 基线提交 `b160f0e`）。
结论以源码和本机实际执行结果为准，README 只作参考。

## 1. 隔离与环境

| 项 | 结果 |
|---|---|
| Git 隔离 | 导入时目录不是 Git 仓库，父目录也不是；已 `git init`，无 remote。原 GitHub 仓库未被触碰 |
| 硬件 | Apple M2，8 核，8 GB 内存，macOS 27.2.1 |
| JDK | Temurin 17.0.17（`/usr/libexec/java_home -v 17`） |
| Maven | 3.10.2，但默认运行在 Homebrew OpenJDK 27 上。基线构建显式指定 `JAVA_HOME=$(/usr/libexec/java_home -v 17)` |
| Docker | Docker Desktop 已安装（CLI 29.8.1），审查时 daemon 未运行，`/var/run/docker.sock` 不存在 |
| 其他工具 | `jq`、`mysql`、`redis-cli` 客户端已安装；`k6`、`jmeter` 未安装 |

## 2. 构建与测试基线

```bash
export JAVA_HOME=$(/usr/libexec/java_home -v 17)
mvn -B clean test
```

| 测试类 | 用例数 | 结果 |
|---|---|---|
| `AccountServiceImplTest` | 6 | 通过 |
| `AuthServiceImplTest` | 2 | 通过 |
| 合计 | 8 | 8 通过，0 失败，0 跳过 |

两组测试均为 Mockito 单元测试，没有连接真实 MySQL/Redis 的测试。
由于 Docker daemon 未运行，基线阶段没有重跑 README 中描述的 19 项 Docker Compose 手工检查。

## 3. 源码结构（单模块，`com.coreledger`）

| 层 | 文件 |
|---|---|
| Controller | `AuthController`、`AccountController`、`AdminController` |
| Service | `AuthServiceImpl`、`AccountServiceImpl`、`AdminServiceImpl` |
| Mapper | 6 个 `BaseMapper`：User、Role、UserRole、Account、AccountTransaction、AuditLog |
| Entity | `User`、`Role`、`UserRole`、`Account`（`@Version`）、`AccountTransaction`、`AuditLog` |
| DTO | request：`RegisterRequest`、`LoginRequest`、`CreateAccountRequest`、`TransactionRequest`；response：5 个 record |
| Security | `JwtTokenProvider`（HS256）、`JwtAuthenticationFilter`、`CustomUserDetailsService`、`CurrentUser`、401/403 handler |
| 横切 | `@Audit` + `AuditAspect`、`RequestIdFilter`（MDC）、`GlobalExceptionHandler`、`ApiResponse` |
| Config | `SecurityConfig`、`MybatisPlusConfig`（乐观锁 + 分页插件）、`OpenApiConfig`、`CoreLedgerProperties` |
| 迁移 | `V1__init_schema.sql`（6 表）、`V2__init_roles.sql` |

技术栈：Spring Boot 3.3.5、MyBatis-Plus 3.5.7、jjwt 0.12.6、springdoc 2.6.0、MySQL 8、Redis 7、Flyway。

## 4. 核心业务实现（源码事实）

- 出入账：`AccountServiceImpl.deposit/withdraw` 上有 `@Transactional`，内部 `changeBalance` 依次执行：Redis `SETNX` 幂等 → 查账户 → 归属/状态校验 → 计算余额 → `updateById`（乐观锁）→ 插入流水 → 幂等 key 置 `COMPLETED` → 删除缓存。
- 幂等：Redis key `idempotency:transaction:{accountId}:{requestId}`；失败时 `finally` 删除 key；数据库 `UK(account_id, request_id)` 兜底。
- 缓存：`GET /accounts/{id}` Cache Aside，空值 `__NULL__` 防穿透。
- 安全：`/api/v1/admin/**` 需要 `ROLE_ADMIN`；Service 层校验账户归属，越权返回 `ACCOUNT_NOT_FOUND`。
- 审计：Controller 方法上的 `@Audit`，切面在事务外，`finally` 写 `audit_logs`。

## 5. 已确认的问题与技术债

| # | 问题 | 位置 | 影响 |
|---|---|---|---|
| B1 | `request.amount().setScale(2)` 未指定舍入模式，金额超过 2 位小数时抛 `ArithmeticException` | `AccountServiceImpl.changeBalance` | 返回 500，应为 400 |
| B2 | 金额没有 `@Digits` 上限 | `TransactionRequest` | 超出 `DECIMAL(19,2)` 时数据库报错，返回 500 |
| B3 | `DuplicateKeyException` 未映射 | `GlobalExceptionHandler` | Redis 被绕过后命中唯一键时返回 500，不是 409 |
| B4 | 缓存删除在事务提交前执行 | `changeBalance` | 并发下可能回填旧值，最长持续缓存 TTL |
| B5 | JSON 格式错误、参数类型错误未处理 | `GlobalExceptionHandler` | 落入 `RuntimeException` 分支返回 500 |
| B6 | 管理端用户列表 `roles` 固定为空列表 | `AdminServiceImpl.listUsers` | 返回信息不完整 |
| B7 | 管理端分页未排序 | `AdminServiceImpl` | 分页顺序不稳定 |
| B8 | `Dockerfile` 写死 jar 名；`application-dev.yml` 为空 | 工程化 | 改名后构建失败；无效配置 |
| B9 | 只有 8 个 Mockito 测试 | `src/test` | 事务、唯一键、乐观锁、安全链没有真实验证 |
| B10 | 只有单账户出入账，没有账户间划转、对账、异步处理 | 业务范围 | LedgerFlow 需要新增 |

## 6. 历史资料处理

| 文件 | 处理 |
|---|---|
| `README.md`、`ARCHITECTURE.md`、`COMMIT_PLAN.md` | 移到 `docs/archive/coreledger/`，内容不改 |
| `FILE_SAVE/README[OutOfDate].md` | 移到 `docs/archive/coreledger/README-early-draft.md`，删除空目录 `FILE_SAVE` |
| `target/` | 构建产物，已在 `.gitignore`，未入库 |
| 敏感信息 | 未发现真实密钥；`.env` 不存在；配置中只有 `change_me` 占位值 |
