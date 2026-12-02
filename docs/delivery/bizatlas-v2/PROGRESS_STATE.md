# BizAtlas V2.0 进度

目标是分阶段完成 BizAtlas 企业级分布式架构与 AI 知识平台升级。V1.x 业务基线是 R81，Git `8d60cca`。第二阶段从 `ecbb6de` 接续，按 [技术与业务盘点](TECHNICAL_INVENTORY.md) 推进。正式切流需要实际领域及部署验收。

| 阶段 | 状态 | 当前依据 |
| --- | --- | --- |
| 01 架构与版本基线 | 依赖与领域设计基线已建立 | JDK21 effective POM、依赖树和双应用制品通过。权威知识与治理 `KEEP_TOGETHER`。生产性能和提取指标在隔离容量测试补测。 [V1 证据](V1_BASELINE.md) · [领域模型](DOMAIN_MODEL.md) |
| 02 微服务基础 | 真实 OIDC、跨实例配额及参考服务动态路由通过 | 两网关使用 Redis 共享配额。真实 Nacos 3.1.1 动态发现目录、搜索、图谱、资源和助手，搜索在新端口重新注册后恢复。真实 Keycloak 26.8.2、MySQL 和 OTLP 已验证。组织目录继续实施。 [实测](FOUNDATION_VERIFICATION.md) · [网关回读](LOCAL_RUNTIME.md#nacos-参考路由) |
| 03 缓存、搜索、图谱与资源 | 三个历史全文发行及在线发行图谱已实测 | 同一进程可并行查询 R73、R80、R81 的独立全文别名。R81 共 2,327 张卡，在线发行查询指定继承卡及增量卡。权威图谱对账 2,196 节点与 2,661 关系。公开响应按发行和当前许可复查。 [全文基线](SEARCH_VERIFICATION.md#参考知识全文基线) · [图谱](GRAPH_VERIFICATION.md#发行拓扑) · [素材](RESOURCE_VERIFICATION.md) |
| 04 核心领域迁移 | 工作稿、送审、审核与发布指针通过隔离演练 | 35 张表及八项 V1 读契约一致。保存、原图跨服务冻结、独立批准、回滚及审核读取均实测。网关探索指针随提交推进，历史精确版本仍可读。规划修订和撤回通过。管理页面及其他生产和治理功能继续迁移。 [跨服务送审](SHADOW_VERIFICATION.md#跨服务送审) · [当前发行](SHADOW_VERIFICATION.md#当前探索发行) |
| 05 事件与任务 | 发布事件联动及对账任务控制实测 | 同一份草稿经生产、送审、批准和发布后，由真实 RocketMQ 交付到 Elasticsearch 和 Neo4j。对账任务在首次投递前可暂停、恢复和取消，已核迟到消息与审计回滚。连续发行水位与其他任务继续实施。 [任务控制](RECONCILIATION_VERIFICATION.md#首次投递前的任务控制) · [跨存储对账](RECONCILIATION_VERIFICATION.md#固定发行跨存储核对) · [图谱联动](GRAPH_VERIFICATION.md#发行拓扑) |
| 06 AI 工程 | 追问和历史回读实测，冻结题召回差距持续 | R81 和在线发行的证据、图谱解释、15 项公式和两种模型已验证。16 个历史回合精确恢复，新回合可同键重放。R73 当前 BM25 前四 0/8，V1 历史为 2/8，事后组合两路为实验 2/8。R80/R81 四题中有四题选中预定证据、两题选齐。 [会话](ASSISTANT_VERIFICATION.md#会话写入与追问) · [冻结题](ASSISTANT_VERIFICATION.md#冻结题证据召回) |
| 07 运维与容量 | 看板、R81 短时混合读及原图对照通过 | 5 千、1 万、5 万构拟搜索及实际 R81 混合读取已回执。网关混合 512 次全部通过，16 客户端段测得 54.94 请求每秒。V1 与 V2 的 PLM 原图交替读取共 128 次，字节和摘要一致。长时容量及其他同路径对照继续验收。 [可观测证据](OBSERVABILITY_VERIFICATION.md) · [混合读与原图](CAPACITY_VERIFICATION.md) · [依赖验证](DEPENDENCY_VERIFICATION.md) |
| 08 最终验收与迁移 | 本机启停及 ARM64 容器基础实测 | 基础、参考和助手模式已实际启动。两个容器以非 root、只读根文件系统运行，真实 MySQL 目录故障时网关 503，恢复后回读 R81。多环境交付、平行流量与切流验收继续实施。 [本机运行](LOCAL_RUNTIME.md#容器基础入口) · [阶段门禁](MIGRATION_PLAN.md) |

从 [当前架构](ARCHITECTURE.md)、[版本选型](TECH_SELECTION.md)、[首条契约](CONTRACTS.md) 与实时 Git 状态接续。运行日志在 `.runtime/bizatlas-v2/`，包括 `foundation-final-build.log`、`dependency-tree.log`、`boundary-request.json`、`boundary-validated.json` 与 `smoke-dev-infra-final.log`。

浏览器首个目录预览通过真实 Keycloak、Chromium、Gateway 和 MySQL 验证。授权读取 R81、拒绝失权、会话注销、目录故障恢复和窄屏键盘操作已实测。运维工作台、其他角色页面及多实例会话仍沿后续切片实施。 [前端架构](FRONTEND_ARCHITECTURE.md) · [预览回执](LOCAL_RUNTIME.md#浏览器目录预览)

预览提交 `63682fa` 的 V2 CI 已通过。随后使用 Chromium 在原 V1 日常入口以读者身份登录，确认业务地图入口可达，并通过原知识页面读取 `check.plm.engineering-change@1` 的 R81 正文和原图。V1 首轮手动精确详情请求曾因 MySQL 查询超时返回 500，沿页面路径复验返回 200。网页发行、MySQL 和种子回执均为 R81。实际回执见 `.runtime/bizatlas-v2/v1-browser-after-preview-readonly.log` 及 `v1-after-browser-preview.log`。 [V2 CI](https://github.com/lirji/BizAtlas/actions/runs/46911392319) · [V1 CI](https://github.com/lirji/BizAtlas/actions/runs/46911392446)

V2 CI 的首次 Lucene 运行遇 Maven Central 429，重跑成功。V1 应用进程和日常 MySQL 在本轮曾相继停止，MySQL 回执显示 Docker 内存不足。使用原 R81 制品及数据库卷恢复，恢复回执为 `.runtime/bizatlas-v2/v1-after-resource-recovery.log`。 [V2 CI 重跑](https://github.com/lirji/BizAtlas/actions/runs/46847854443)

## 第二阶段当前批次

| 交付 | 状态和恢复入口 |
| --- | --- |
| 技术与迁移盘点 | 已核工程、运行证据、技术等级、角色和正式迁移缺口。 [盘点](TECHNICAL_INVENTORY.md) |
| 历史精确过滤、授权后备候选 | 真实 Gateway、Elasticsearch 和 MySQL 通过，三个授权回归通过。 [检索验收](SEARCH_VERIFICATION.md#候选补召回与授权) |
| Lucene 与 Elasticsearch 全文实验 | 已交付可复跑实验，R73 前四仍为 0/8，留出 R80/R81 合计 4/4。两个指标保持独立。 [同快照实验](SEARCH_VERIFICATION.md#同一全文快照的跨引擎实验) |
| 网关全文与模型入口配额 | 两个真实网关和 Redis 通过跨实例隔离、失权及耗尽回归，上游由受控测试服务响应。 [配额复验](FOUNDATION_VERIFICATION.md#全文检索与模型入口配额) |
| 治理出箱批次 | 真 MySQL 与 RocketMQ 已通过。覆盖批次部分成功、租约过期、同键重投及有界执行。 [治理事件回执](RECONCILIATION_VERIFICATION.md#治理撤回事件投递) |
| R81 全文短时复验 | Gateway、Elasticsearch 和隔离 MySQL 共 128/128 通过。16 客户端 p95 为 1,723.30 ms。 [容量及资源](CAPACITY_VERIFICATION.md#第二阶段-r81-全文短时复验) |
| 标杆业务链路 | 接续阶段 05 的发布事件回执及恢复。治理事件的持续消费、死信回放和跨投影水位仍待验证，再扩展缓存、质量及 AI 的订阅和对账。 |

本轮 V2 Maven 共十个业务制品构建通过，含三项搜索回归、三项架构边界及一项真实 MySQL Testcontainers。V1 日常网页、数据库和种子回读仍一致为 R81。记录在 `.runtime/bizatlas-v2/stage2-maven.log` 和 `stage2-v1-readback.log`。
