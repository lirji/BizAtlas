# BizAtlas V2.0 进度

目标是分阶段完成 BizAtlas 企业级分布式架构与 AI 知识平台升级。基线 V1.x R81，Git `8d60cca`。正式切流需要实际领域及部署验收。

| 阶段 | 状态 | 当前依据 |
| --- | --- | --- |
| 01 架构与版本基线 | 依赖与领域设计基线已建立 | JDK21 effective POM、依赖树和双应用制品通过。权威知识与治理 `KEEP_TOGETHER`。生产性能和提取指标在隔离容量测试补测。 [V1 证据](V1_BASELINE.md) · [领域模型](DOMAIN_MODEL.md) |
| 02 微服务基础 | 首条链路、基础治理及追踪通过 | 真实 Nacos 3.1.1、集中配置、Spring Security、Flyway、MySQL 与 OTLP 已验证。目录分主体限流可恢复，下游失联返回 503。跨实例配额及真实组织身份待验收。 [实测](FOUNDATION_VERIFICATION.md) |
| 03 缓存、搜索、图谱与资源 | 目录缓存、三种搜索及图谱投影已实测 | 同一 R81 参考快照的六条用例经 Lucene、MySQL 和 Elasticsearch 验证，并完成别名回退。Neo4j 从授权 V1 实际关系验证 PLM 两跳。S3 接入继续实施。网页图谱和动态授权消费仍待相关接口迁移。 [缓存实测](FOUNDATION_VERIFICATION.md#固定发行目录缓存) · [检索](SEARCH_VERIFICATION.md) · [图谱](GRAPH_VERIFICATION.md) |
| 04–08 | 待开始 | [依赖、完成条件与回退](MIGRATION_PLAN.md) |

从 [当前架构](ARCHITECTURE.md)、[版本选型](TECH_SELECTION.md)、[首条契约](CONTRACTS.md) 与实时 Git 状态接续。运行日志在 `.runtime/bizatlas-v2/`，包括 `foundation-final-build.log`、`dependency-tree.log`、`boundary-request.json`、`boundary-validated.json` 与 `smoke-dev-infra-final.log`。

V2 CI 的首次 Lucene 运行遇 Maven Central 429，重跑成功。V1 日常入口曾停止，原 R81 制品及库已恢复，HTTP 再次通过。 [V2 CI 重跑](https://github.com/lirji/BizAtlas/actions/runs/46847854443)
