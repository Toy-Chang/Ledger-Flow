# IMPLEMENTATION_PLAN — 开发任务

> 状态（2026-11-30）：S1–S6 的代码已完成并编译通过；S6 中只执行了单元测试；S7 压测脚本已编写、未执行；S8 文档已完成。详见 `docs/TEST_REPORT.md`。

每个 Stage 结束时：`mvn -B verify` 通过后做一次本地 Commit。

| Stage | 任务 | 依赖 | 优先级 |
|---|---|---|---|
| S1 基础改造 | 父 POM + `ledgerflow-common` + `ledgerflow-account-service`；`git mv` 迁移 CoreLedger 代码；改包名；修 B1–B8；原 8 个单元测试迁移并通过 | — | P0 |
| S2 划转 | account：V3 迁移、`TransferPostingService`（锁序记账、拒绝、冲正）、内部接口与内部令牌；transfer：服务骨架、V1 迁移、划转单、状态机、请求幂等、JWT 验签 | S1 | P0 |
| S3 可靠消息 | `ledgerflow-messaging`：outbox、relay（退避、FAILED、重投）、消费幂等模板、业务死信；两服务 V4/V2 迁移；命令/结果监听器；恢复任务（回查、重发、转人工）；Trace ID 透传 | S2 | P0 |
| S4 对账 | account：对账数据接口、完整性检查；transfer：对账任务（定时 + 手动）、比对器、差错登记、自动同步、管理员处理（同步/冲正/关闭） | S3 | P0 |
| S5 工程化 | Actuator、Prometheus 指标；Dockerfile（多模块）；`deploy/docker-compose.yml`（MySQL、Redis、RocketMQ、两服务，可选 Prometheus）；OpenAPI；GitHub Actions | S3 | P0/P1 |
| S6 测试 | 单元测试（状态机、比对器、退避、金额）；Testcontainers 集成测试（MySQL+Redis：出入账回归、并发、记账幂等、回滚、消费幂等、死信、对账、安全）；`scripts/e2e.sh`（真实 RocketMQ：主流程、重复、宕机恢复、对账） | S1–S5 | P0 |
| S7 压测 | `perf/transfer.js`（k6，经 Docker 运行）；压测后执行完整性检查和对账，记录实测数据 | S5 | P0 |
| S8 文档 | 根目录 README、更新 ARCHITECTURE、测试报告 `docs/TEST_REPORT.md` | 全部 | P0 |

## 资源约束下的执行顺序

本机 8 GB 内存。测试按"单元 → Testcontainers → Compose E2E → 压测"递进，每步结束后停止容器再进入下一步，不同时运行 Testcontainers 和完整 Compose。
