# BizAtlas V2.0 进度

目标是分阶段完成 BizAtlas 企业级分布式架构与 AI 知识平台升级。基线 V1.x R81，Git `8d60cca`。正式切流需要实际领域及部署验收。

| 阶段 | 状态 | 当前依据 |
| --- | --- | --- |
| 01 架构与版本基线 | 已验证 | JDK21 effective POM、依赖树和双应用制品通过。边界评估重放读取代码，权威知识与治理 `KEEP_TOGETHER`，AI 与搜索的生产拆分证据待补 |
| 02 微服务基础 | 首条链路通过 | 静态寻址及实际 Nacos 3.1.1 寻址均通过。网关、读取服务、Spring Security、集中配置、Flyway 和 MySQL 驱动了 R81 目录读取。基础跨服务追踪继续实施。 [实测](FOUNDATION_VERIFICATION.md) |
| 03–08 | 待开始 | [依赖、完成条件与回退](MIGRATION_PLAN.md) |

从 [当前架构](ARCHITECTURE.md)、[版本选型](TECH_SELECTION.md)、[首条契约](CONTRACTS.md) 与实时 Git 状态接续。运行日志在 `.runtime/bizatlas-v2/`，包括 `foundation-final-build.log`、`dependency-tree.log`、`boundary-request.json`、`boundary-validated.json` 与 `smoke-dev-infra-final.log`。
