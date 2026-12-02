# BizAtlas V2.0 进度

目标是分阶段完成 BizAtlas 企业级分布式架构与 AI 知识平台升级。基线 V1.x R81，Git `8d60cca`。正式切流需要实际领域及部署验收。

| 阶段 | 状态 | 当前依据 |
| --- | --- | --- |
| 01 架构与版本基线 | 依赖与领域设计基线已建立 | JDK21 effective POM、依赖树和双应用制品通过。权威知识与治理 `KEEP_TOGETHER`。生产性能和提取指标在隔离容量测试补测。 [V1 证据](V1_BASELINE.md) · [领域模型](DOMAIN_MODEL.md) |
| 02 微服务基础 | 首条链路、真实 OIDC、跨实例配额及追踪通过 | 真实 Nacos 3.1.1、Keycloak 26.8.2、MySQL 和 OTLP 已验证。两网关使用 Redis 共享目录配额，已复验重启、故障与恢复。搜索、图谱、图片通过本机统一网关。组织目录继续实施。 [实测](FOUNDATION_VERIFICATION.md) · [网关回读](LOCAL_RUNTIME.md) |
| 03 缓存、搜索、图谱与资源 | 四条基础切片，在线图谱及素材已实测 | 已验证目录缓存、三引擎、别名回退、PLM 在线两跳、S3 PNG 回读与撤回复查。全文动态授权、图谱页面及其他媒体继续迁移。 [缓存](FOUNDATION_VERIFICATION.md#固定发行目录缓存) · [检索](SEARCH_VERIFICATION.md) · [图谱](GRAPH_VERIFICATION.md) · [素材](RESOURCE_VERIFICATION.md) |
| 04 核心领域迁移 | 审核撤回、草稿保存、规划创建及修订演练通过 | 35 张表及八项 V1 读契约一致。实测草稿保存和项目修订的回滚、并发及重放。审核提交、实时跨服务权威及其他生产与治理功能继续迁移。 [影子恢复](SHADOW_VERIFICATION.md) |
| 05 事件与任务 | R81 对账、周期任务和撤回链路通过 | 账目链路 175/175，XXL-JOB 3.5.0 定时回读。撤回由 MySQL 经 RocketMQ 到 Neo4j，断连、重复、乱序与图谱重建已实测。其他写事件、死信及跨存储水位继续实施。 [对账实测](RECONCILIATION_VERIFICATION.md) · [图谱消费](GRAPH_VERIFICATION.md#治理事件与重建) |
| 06 AI 工程 | 图谱取证、HTTP 解释、确定性计算及 MCP 通过 | 两种 Ollama 模型、15 个公式及融合检索实测。HTTP 保留各步原证据，生成期间的撤回拒绝披露。自动检索、流式、历史会话及独立全量评测继续实施。 [模型与计算](ASSISTANT_VERIFICATION.md) · [融合验证](SEARCH_VERIFICATION.md#目录关键词与向量融合) |
| 07 运维与容量 | 搜索容量、架构门禁、实链路与指标通过 | 完成 5 千、1 万、5 万构拟知识规模和运行依赖复扫。真实 R81 进入 Tempo 与 Prometheus，覆盖缓存、JVM、连接池及目录故障。Grafana 浏览器、跨依赖追踪和全链路容量继续验收。 [可观测证据](OBSERVABILITY_VERIFICATION.md) · [容量预演](CAPACITY_VERIFICATION.md) · [依赖验证](DEPENDENCY_VERIFICATION.md) |
| 08 最终验收与迁移 | 本机启停与七服务助手预演通过 | 基础、参考及助手模式已实际启动。覆盖启动失败回滚、R81 在线回读及助手独立降级。多环境交付、平行流量与迁移继续验收。 [本机运行](LOCAL_RUNTIME.md) · [阶段门禁](MIGRATION_PLAN.md) |

从 [当前架构](ARCHITECTURE.md)、[版本选型](TECH_SELECTION.md)、[首条契约](CONTRACTS.md) 与实时 Git 状态接续。运行日志在 `.runtime/bizatlas-v2/`，包括 `foundation-final-build.log`、`dependency-tree.log`、`boundary-request.json`、`boundary-validated.json` 与 `smoke-dev-infra-final.log`。

Grafana 官方镜像已有摘要校验通过的 ARM64 制品，在 `.runtime/bizatlas-v2/grafana-image-load.log` 检查载入状态，再执行登录与看板查询。

V2 CI 的首次 Lucene 运行遇 Maven Central 429，重跑成功。V1 应用进程和日常 MySQL 在本轮曾相继停止，MySQL 回执显示 Docker 内存不足。使用原 R81 制品及数据库卷恢复，恢复回执为 `.runtime/bizatlas-v2/v1-after-resource-recovery.log`。 [V2 CI 重跑](https://github.com/lirji/BizAtlas/actions/runs/46847854443)
