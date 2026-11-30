# ACCEPTANCE_CRITERIA — 验收标准

每项需要有可复现的证据：测试类名、脚本输出或命令结果。无法执行的项标记为"未验证"并写明原因。

## 1. 功能

| 编号 | 标准 | 证据 |
|---|---|---|
| A1 | CoreLedger 原有 12 个接口在 account-service 中行为不变 | 原 8 个单元测试 + `AccountApiIT` |
| A2 | 划转成功后：转出账户减少、转入账户增加相同金额，两条流水，划转单 `SUCCEEDED` | `TransferPostingServiceIT`、`e2e.sh` |
| A3 | 余额不足 / 账户停用 / 非本人账户：划转单 `FAILED`，余额与流水不变 | `TransferPostingServiceIT`、`e2e.sh` |
| A4 | 非法金额（≤0、超过 2 位小数、超过上限）、自转：400，不建单 | 单元测试 + `TransferApiIT` |
| A5 | 同一 `requestId` 重复提交：返回同一划转单；参数不同返回 409 | `TransferApiIT` |
| A6 | 对账能识别 5 类差错；可自动处理的已处理；资金类差错需人工；重复处理被拒绝 | `ReconciliationComparatorTest`、`ReconciliationIT`、`e2e.sh` |

## 2. 一致性与可靠性

| 编号 | 标准 | 证据 |
|---|---|---|
| C1 | 同一命令消息投递 N 次只记账一次 | `TransferCommandHandlerIT` |
| C2 | 消费端事务失败时余额、流水、消费日志全部回滚 | `TransferCommandHandlerIT` |
| C3 | 重试耗尽写入死信表，可重投 | `TransferCommandHandlerIT` / `DeadLetter` 相关测试 |
| C4 | 发送失败时 outbox 退避重试，超过上限为 `FAILED`，可重置 | `OutboxRelayIT` |
| C5 | 迟到/乱序结果不改变终态 | `TransferStateIT` |
| C6 | Account Service 停机期间提交的划转，在其恢复后完成 | `e2e.sh` 故障段 |
| C7 | 并发划转（含 A→B 与 B→A 交叉）后：无死锁导致的失败堆积，总余额守恒，完整性检查无差错 | `ConcurrentTransferIT`、压测后检查 |
| C8 | 同账户并发出入账：乐观锁冲突被检测，成功笔数与余额变化一致 | `AccountConcurrencyIT` |

## 3. 安全

| 编号 | 标准 | 证据 |
|---|---|---|
| S1 | 无 token 401；普通用户访问管理端 403；伪造签名 401 | `AccountApiIT`、`TransferApiIT` |
| S2 | `/internal/**` 无内部令牌 401，带 JWT 也不能访问 | `InternalApiIT` |
| S3 | 仓库中无真实密钥；`.env` 被忽略 | `git ls-files` 检查 |

## 4. 工程化

| 编号 | 标准 | 证据 |
|---|---|---|
| E1 | `mvn -B verify` 在 JDK 17 下通过（含 Testcontainers） | 构建输出 |
| E2 | `docker compose up` 启动全部组件，健康检查通过 | `e2e.sh` 前置步骤 |
| E3 | k6 压测有真实输出；压测后完整性检查、对账无资金差错 | `docs/TEST_REPORT.md` |
| E4 | README 与源码一致，不含 CoreLedger 旧描述中已失效的内容 | 人工审查 |
