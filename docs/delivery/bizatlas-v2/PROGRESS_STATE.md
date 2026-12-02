# BizAtlas V2.0 进度

目标是分阶段完成 BizAtlas 企业级分布式架构与 AI 知识平台升级。基线 V1.x R81，Git `8d60cca`。正式切流需要实际领域及部署验收。

| 阶段 | 状态 | 当前依据 |
| --- | --- | --- |
| 01 架构与版本基线 | 依赖与领域设计基线已建立 | JDK21 effective POM、依赖树和双应用制品通过。权威知识与治理 `KEEP_TOGETHER`。生产性能和提取指标在隔离容量测试补测。 [V1 证据](V1_BASELINE.md) · [领域模型](DOMAIN_MODEL.md) |
| 02 微服务基础 | 真实 OIDC、跨实例配额及参考服务动态路由通过 | 两网关使用 Redis 共享配额。真实 Nacos 3.1.1 动态发现目录、搜索、图谱、资源和助手，搜索在新端口重新注册后恢复。真实 Keycloak 26.8.2、MySQL 和 OTLP 已验证。组织目录继续实施。 [实测](FOUNDATION_VERIFICATION.md) · [网关回读](LOCAL_RUNTIME.md#nacos-参考路由) |
| 03 缓存、搜索、图谱与资源 | R81 全文基线、增量搜索、图谱及素材回读已实测 | 目录缓存、三引擎、PLM 在线两跳与真实 S3 已验证。R81 2,327 张卡经权威全量回填并逐条对账，网关读取先核对精确权限。撤回后重建原子换别名。其他发行的全文覆盖、图谱页面及其他媒体继续迁移。 [缓存](FOUNDATION_VERIFICATION.md#固定发行目录缓存) · [全文基线](SEARCH_VERIFICATION.md#参考知识全文基线) · [图谱](GRAPH_VERIFICATION.md) · [素材](RESOURCE_VERIFICATION.md) |
| 04 核心领域迁移 | 工作稿、跨服务送审、探索发布及审核读取通过隔离演练 | 35 张表及八项 V1 读契约一致。保存、原图跨服务冻结、独立批准、审计回滚、审核队列和历史详情均实测。图片串用及在途失权拒绝披露。规划修订、撤回及历史回读通过。管理页面及其他生产和治理功能继续迁移。 [跨服务送审](SHADOW_VERIFICATION.md#跨服务送审) · [审核浏览](SHADOW_VERIFICATION.md#审核浏览) |
| 05 事件与任务 | 跨存储核对及发布和撤回索引通过 | R81 MySQL、Elasticsearch 175/175、Neo4j 9/8 及 MinIO 原 PNG 已核对。同一份草稿已从生产保存、送审、批准、发布及 RocketMQ 交付到 Elasticsearch，实测失联、重复和迟到发布。图谱发布联动、连续发行水位与其他任务继续实施。 [跨存储对账](RECONCILIATION_VERIFICATION.md#固定发行跨存储核对) · [索引撤回](SEARCH_VERIFICATION.md#已发布版本的索引撤回) |
| 06 AI 工程 | 图谱取证、HTTP 解释与计算及 MCP 通过 | 两种 Ollama 模型、15 个公式及融合检索实测。HTTP 保留各步原证据，生成期间的撤回拒绝披露。模型代理关闭时网关仍可精确计算。自动检索、流式、历史会话及独立全量评测继续实施。 [模型与计算](ASSISTANT_VERIFICATION.md) · [融合验证](SEARCH_VERIFICATION.md#目录关键词与向量融合) |
| 07 运维与容量 | 搜索容量、架构门禁、实链路与看板通过 | 完成 5 千、1 万、5 万构拟知识规模和运行依赖复扫。真实 R81 进入 Tempo 与 Prometheus，Grafana 浏览器可查网关 p95、缓存、JVM、连接池及调用边。跨依赖追踪和全链路容量继续验收。 [可观测证据](OBSERVABILITY_VERIFICATION.md) · [容量预演](CAPACITY_VERIFICATION.md) · [依赖验证](DEPENDENCY_VERIFICATION.md) |
| 08 最终验收与迁移 | 本机启停与七服务助手预演通过 | 基础、参考及助手模式已实际启动。覆盖启动失败回滚、R81 在线回读及助手独立降级。多环境交付、平行流量与迁移继续验收。 [本机运行](LOCAL_RUNTIME.md) · [阶段门禁](MIGRATION_PLAN.md) |

从 [当前架构](ARCHITECTURE.md)、[版本选型](TECH_SELECTION.md)、[首条契约](CONTRACTS.md) 与实时 Git 状态接续。运行日志在 `.runtime/bizatlas-v2/`，包括 `foundation-final-build.log`、`dependency-tree.log`、`boundary-request.json`、`boundary-validated.json` 与 `smoke-dev-infra-final.log`。

V2 CI 的首次 Lucene 运行遇 Maven Central 429，重跑成功。V1 应用进程和日常 MySQL 在本轮曾相继停止，MySQL 回执显示 Docker 内存不足。使用原 R81 制品及数据库卷恢复，恢复回执为 `.runtime/bizatlas-v2/v1-after-resource-recovery.log`。 [V2 CI 重跑](https://github.com/lirji/BizAtlas/actions/runs/46847854443)
