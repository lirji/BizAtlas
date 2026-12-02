# BizAtlas V2.0 进度

目标是分阶段完成 BizAtlas 企业级分布式架构与 AI 知识平台升级。基线 V1.x R81，Git `8d60cca`。正式切流需要实际领域及部署验收。

| 阶段 | 状态 | 当前依据 |
| --- | --- | --- |
| 01 架构与版本基线 | 依赖与领域设计基线已建立 | JDK21 effective POM、依赖树和双应用制品通过。权威知识与治理 `KEEP_TOGETHER`。生产性能和提取指标在隔离容量测试补测。 [V1 证据](V1_BASELINE.md) · [领域模型](DOMAIN_MODEL.md) |
| 02 微服务基础 | 首条链路、真实 OIDC、基础治理及追踪通过 | 真实 Nacos 3.1.1、Keycloak 26.8.2、集中配置、MySQL 与 OTLP 已验证。目录分主体限流可恢复，下游失联返回 503。跨实例配额及实际组织目录接入待验收。 [实测](FOUNDATION_VERIFICATION.md) |
| 03 缓存、搜索、图谱与资源 | 四条基础切片已实测 | 目录缓存、三引擎及别名回退、PLM 精确两跳、PNG 经本地和 S3 条件写回读已验证。全文动态授权、图谱页面和在线资源服务仍待接入权威领域。 [缓存](FOUNDATION_VERIFICATION.md#固定发行目录缓存) · [检索](SEARCH_VERIFICATION.md) · [图谱](GRAPH_VERIFICATION.md) · [素材](RESOURCE_VERIFICATION.md) |
| 04 核心领域迁移 | 影子恢复、权威读及首条治理写通过 | 35 张表及八项 V1 读契约一致。真实库验证精确成员、图谱、身份停用和审核撤回事务。继续迁移其余治理权限、生产与规划。 [影子恢复](SHADOW_VERIFICATION.md) |
| 05 事件与任务 | R81 对账、周期任务和撤回链路通过 | 账目链路 175/175，XXL-JOB 3.5.0 定时回读。撤回由 MySQL 经 RocketMQ 到 Neo4j，断连、重复、乱序与图谱重建已实测。其他写事件、死信及跨存储水位继续实施。 [对账实测](RECONCILIATION_VERIFICATION.md) · [图谱消费](GRAPH_VERIFICATION.md#治理事件与重建) |
| 06 AI 工程 | 本机模型、版本化提示和混合检索首批通过 | Spring AI 2.0.3 在两种真实 Ollama 模型上回读 R81 分类和 Token。175 模块的词法与语义路径已实测，向量尚无质量收益证据。图谱取证、流式、MCP 和评测继续实施。 [模型实测](ASSISTANT_VERIFICATION.md) · [融合验证](SEARCH_VERIFICATION.md#目录关键词与向量融合) |
| 07–08 | 待开始 | [依赖、完成条件与回退](MIGRATION_PLAN.md) |

从 [当前架构](ARCHITECTURE.md)、[版本选型](TECH_SELECTION.md)、[首条契约](CONTRACTS.md) 与实时 Git 状态接续。运行日志在 `.runtime/bizatlas-v2/`，包括 `foundation-final-build.log`、`dependency-tree.log`、`boundary-request.json`、`boundary-validated.json` 与 `smoke-dev-infra-final.log`。

V2 CI 的首次 Lucene 运行遇 Maven Central 429，重跑成功。V1 应用进程和日常 MySQL 在本轮曾相继停止，MySQL 回执显示 Docker 内存不足。使用原 R81 制品及数据库卷恢复，恢复回执为 `.runtime/bizatlas-v2/v1-after-resource-recovery.log`。 [V2 CI 重跑](https://github.com/lirji/BizAtlas/actions/runs/46847854443)
