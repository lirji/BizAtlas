# BizAtlas V2.0 进度

目标是分阶段完成 BizAtlas 企业级分布式架构与 AI 知识平台升级。基线 V1.x R81，Git `8d60cca`。正式切流需要实际领域及部署验收。

| 阶段 | 状态 | 当前依据 |
| --- | --- | --- |
| 01 架构与版本基线 | 依赖与领域设计基线已建立 | JDK21 effective POM、依赖树和双应用制品通过。权威知识与治理 `KEEP_TOGETHER`。生产性能和提取指标在隔离容量测试补测。 [V1 证据](V1_BASELINE.md) · [领域模型](DOMAIN_MODEL.md) |
| 02 微服务基础 | 首条链路与跨服务追踪通过 | 真实 Nacos 3.1.1、集中配置、Spring Security、Flyway 与 MySQL 已读取 R81 目录。显式开启导出后已观测相同追踪中的父子 span。治理及真实组织身份待验收。 [实测](FOUNDATION_VERIFICATION.md) |
| 03 缓存、搜索、图谱与资源 | 缓存已着手，未经验证 | 针对固定发行模块目录接入 Caffeine，Redis 启用后作为共享层。下一步完成实际分层回读、Redis 不可用及授权回归，再推进独立派生读取 |
| 04–08 | 待开始 | [依赖、完成条件与回退](MIGRATION_PLAN.md) |

从 [当前架构](ARCHITECTURE.md)、[版本选型](TECH_SELECTION.md)、[首条契约](CONTRACTS.md) 与实时 Git 状态接续。运行日志在 `.runtime/bizatlas-v2/`，包括 `foundation-final-build.log`、`dependency-tree.log`、`boundary-request.json`、`boundary-validated.json` 与 `smoke-dev-infra-final.log`。
