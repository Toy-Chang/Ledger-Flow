# TEST_REPORT — 测试状态

记录日期：2026-11-30。环境：Apple M2 / 8 GB / macOS 27.2.1，Temurin 17.0.17，Maven 3.10.2。

## 1. 已执行

```bash
export JAVA_HOME=$(/usr/libexec/java_home -v 17)
mvn -B install -DskipITs
```

结果：4 个模块编译通过；单元测试 33 个，全部通过（0 失败，0 跳过）。

| 模块 | 测试类 | 用例数 | 结果 |
|---|---|---|---|
| common | `MoneyTest` | 3 | 通过 |
| messaging | `OutboxRelayTest` | 4 | 通过 |
| messaging | `ReliableMessageListenerTest` | 3 | 通过 |
| account | `AccountServiceImplTest`（CoreLedger 原有） | 6 | 通过 |
| account | `AuthServiceImplTest`（CoreLedger 原有） | 2 | 通过 |
| account | `TransferPostingServiceTest` | 5 | 通过 |
| transfer | `TransferStatusTest` | 3 | 通过 |
| transfer | `ReconciliationComparatorTest` | 7 | 通过 |

集成测试源码已编译（`test-compile` 通过），但未运行。

## 2. 已编写、未执行（未验证）

| 类型 | 位置 | 内容 | 运行方式 |
|---|---|---|---|
| Testcontainers IT | `ledgerflow-account-service/src/test/.../it/AccountApiIT` | CoreLedger 出入账回归、重复 requestId 409、3 位小数 400、401/403、内部接口令牌 | `mvn verify`（需要 Docker） |
| Testcontainers IT | `.../it/TransferPostingIT` | 重复投递只记账一次、重新下发不重复记账、余额不足拒绝、事务回滚与死信、A↔B 交叉并发守恒 | 同上 |
| Testcontainers IT | `ledgerflow-transfer-service/src/test/.../it/TransferFlowIT` | 建单幂等、非法参数、乱序结果、outbox 失败重试、恢复任务回查/重发/转人工、对账自动同步与重跑去重 | 同上 |
| E2E | `scripts/e2e.sh` | Compose 全栈（真实 RocketMQ）：主流程、重复请求、余额不足、越权、Account 停机期间提交后恢复、对账 | `docker compose up -d --build && ./scripts/e2e.sh` |
| 压测 | `perf/transfer.js` | k6 恒定并发提交划转；压测后调用完整性检查 | 见脚本头部注释 |
| CI | `.github/workflows/ci.yml` | `mvn -B verify` | 推送到 GitHub 后由 Actions 执行 |

未执行原因：本机 Docker daemon 未运行，且 2026-11-30 的范围调整把集成测试、压测和故障注入移出本次任务。

## 3. 未覆盖

- 同账户并发出入账的乐观锁冲突没有自动化测试（CoreLedger 原 README 记录为手工验证，本次未重跑）。
- 账户停用（`ACCOUNT_DISABLED`）的划转拒绝没有单独测试用例。
- 管理端冲正、人工取消、死信重投只有代码，没有测试。
- 没有任何性能数据。
