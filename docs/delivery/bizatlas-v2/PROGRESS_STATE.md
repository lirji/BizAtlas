# BizAtlas V2.0 进度

目标是分阶段完成 BizAtlas 企业级分布式架构与 AI 知识平台升级。V1.x 业务基线是 R81，Git `8d60cca`。第二阶段从 `ecbb6de` 接续，按 [技术与业务盘点](TECH_STACK.md) 推进。正式切流需要实际领域及部署验收。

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
| 技术与迁移盘点 | 已核工程、运行证据、技术等级、角色和正式迁移缺口。 [盘点](TECH_STACK.md) |
| 历史精确过滤、授权后备候选 | 真实 Gateway、Elasticsearch 和 MySQL 通过，三个授权回归通过。 [检索验收](SEARCH_VERIFICATION.md#候选补召回与授权) |
| Lucene 与 Elasticsearch 全文实验 | 已交付可复跑实验，R73 前四仍为 0/8，留出 R80/R81 合计 4/4。两个指标保持独立。 [同快照实验](SEARCH_VERIFICATION.md#同一全文快照的跨引擎实验) |
| 网关全文与模型入口配额 | 两个真实网关和 Redis 通过跨实例隔离、失权及耗尽回归，上游由受控测试服务响应。 [配额复验](FOUNDATION_VERIFICATION.md#全文检索与模型入口配额) |
| 治理出箱批次 | 真 MySQL 与 RocketMQ 已通过。覆盖批次部分成功、租约过期、同键重投及有界执行。 [治理事件回执](RECONCILIATION_VERIFICATION.md#治理撤回事件投递) |
| R81 全文短时复验 | Gateway、Elasticsearch 和隔离 MySQL 共 128/128 通过。16 客户端 p95 为 1,723.30 ms。 [容量及资源](CAPACITY_VERIFICATION.md#第二阶段-r81-全文短时复验) |
| 技术资产沉淀 | 已复核 V1/V2 依赖树、锁文件和运行证据。统一表的 54 行、L0–L6 汇总、十模块目录和新增文档链接已通过校验。 [总账](TECH_STACK.md) · [长期规则](../../../AGENTS.md#后续研发约束) |
| 标杆业务链路 | 接续阶段 05 的发布事件回执及恢复。治理事件的持续消费、死信回放和跨投影水位仍待验证，再扩展缓存、质量及 AI 的订阅和对账。 |

本轮 V2 Maven 共十个业务制品构建通过，含三项搜索回归、三项架构边界及一项真实 MySQL Testcontainers。V1 日常网页、数据库和种子回读仍一致为 R81。记录在 `.runtime/bizatlas-v2/stage2-maven.log` 和 `stage2-v1-readback.log`。

## L5 深度改造当前批次

| 交付 | 实际验收及下一门禁 |
| --- | --- |
| 事件 Schema | 三类事件实接四个制品。四项契约回归通过，真实对账失败重拉后 175/175。L1 升 L4，治理版本共存与死信仍待验。 [证据](RECONCILIATION_VERIFICATION.md#事件-schema-运行校验) |
| Neo4j 发布回执 | 真实 Broker、MySQL 和 Neo4j 回读 2,196 节点、2,661 关系，重复投递只保存一个回执，同键异参失败。继续覆盖 ES 治理消费水位、持续运行及跨投影对账。 [证据](GRAPH_VERIFICATION.md#图谱发布消费回执) |
| 多服务 OpenAPI | 八个服务生成 27 个操作，目录和搜索建立兼容基线。L0 升 L4，条件写及其余接口的自动门禁待扩。 [证据](TECH_ACCEPTANCE.md#多服务-openapi-实测) |
| 全文向量试验 | R73 RRF 前四 1/8，既有留出从 4/4 降至 2/4。系统成员与模型改写复验达 2/8，保住既有留出 4/4，新留出仍 0/4，搜索门禁继续 HOLD。 [实测](SEARCH_VERIFICATION.md#全文向量与融合复验) |
| Loki 与 Tempo | R81 目录成功、503 与重启恢复均入库可查。L2 升 L4，Loki 接收端故障、长时及 MQ 追踪继续验证。 [证据](OBSERVABILITY_VERIFICATION.md#loki-目录排障) |

计划维护单元 54，实际接入 51，完整验收 6，正式运行 0。Maven 构建十个制品，搜索三项、权威架构三项、事件契约四项和真实 MySQL 一项通过。检查点及回执使用本仓库隔离运行目录的 `l5-` 前缀。专业搜索仍须用同快照和新留出实测，正式切换依八阶段门禁。 [总账](TECH_STACK.md) · [专项](MIGRATION_PLAN.md#l5-深度改造专项)

## 核心技术集中验收

当前批次按《Java 工程规范收尾与核心技术完整验收》集中验收。采用组内原位点续读、真实故障复现和技术逐项判级。54 项总账中实际接入 51 项，L4 为 45 项，L5 为 6 项，L0 为 3 项。

| 本批取得的证据 | 验收结果及剩余边界 |
| --- | --- |
| 治理消息与权威一致性 | 持久死信、新旧制品的原消费组续读、日志写入失败保留位点、原 UUID 回放、命令幂等和精确单事件核对通过。双队列和每组双实例确认 168 份物理投递，停实例后两组双队列都追到 84/84。跨业务共同水位、长时混合负载、自动补偿、缓存及 AI 治理订阅继续验收。 [实测](RECONCILIATION_VERIFICATION.md#治理死信与权威原事件回放) |
| 目录缓存与服务治理 | 16 个冷请求回源一次，16 个固定发行缺失模块请求回源一次，未装载发行两次均回源。复验 L1/L2、Redis 失联、暖缓存验签、网关 429/503 与父子跨度。Nacos 复验 R80→R81→R80 启动加载式回滚。热刷新、知识撤回跨实例失效和故障峰值待验。 [实测](FOUNDATION_VERIFICATION.md) |
| Java 规范 | 将治理主题及消费组收回共享契约。V1/V2 共 239 个生产 Java 文件通过 AST 门禁，30 项已登记诊断，新增未归类 0。临时源码重复声明治理主题被拒绝。按全项目验收清单跟踪业务状态、类型、Prompt、限流、连接池和访问层的业务验收。 [验收清单](../../technical-design/08-Java工程规范与重构.md#java-代码质量验收清单) |
| 本机完整只读进程图 | 九 HTTP 进程同时就绪，八服务 27 个 OpenAPI 操作，规划读 20 项实际项目，生产读一份真实草稿，对账制品同时访问已迁移隔离库。目录停机 503，重启恢复原 R81 内容。容器写拓扑、混合负载、长时运行和整体回滚尚待验。 [本机拓扑](LOCAL_RUNTIME.md#九服务只读演练) |
| 搜索、AI 与迁移 | 沿用 R81 应用集前四命中 39/80、独立题 0/4 和 R73 重排 2/8、p95 9.68 秒的最后有效基线。隔离制品的回放验证覆盖知识治理权威及两个投影，正式角色、页面、双写约束和全量追平仍用原切流门禁判断。 [搜索](SEARCH_VERIFICATION.md#分类评估与段落融合) · [切流](MIGRATION_PLAN.md#切流预演与回退顺序) |

| 切片 | 实测状态 |
| --- | --- |
| 同快照搜索诊断 | R73、R80、R81 与 R81 新留出已回执。R73 16 条证据全在索引，11 条落在 ES 前 75 外。CJK 段落试验将 R73 Recall@75 从 31.25% 提高到 62.5%，固定题前四仅 1/8，新留出 0/4。相关性门禁保留。 [逐题诊断](SEARCH_VERIFICATION.md#逐查询检索诊断) |
| 治理消费持续运行 | Search 与 Graph 发布单队列确认位点 8→12，双队列分别为 4 和 8。隔离库多轮撤回已实测 503 后追平，重复和迟到消息按原键回查。多实例重平衡、长时负载和完整跨投影对账继续验收。 [消费回执](RECONCILIATION_VERIFICATION.md#治理投影逐批确认与恢复) |
| 分类搜索评估 | 80 题的 ES BM25 前四 33/80，CJK 段落 36/80，RRF 39/80。R73 融合 1/8，R81 独立留出 0/4。搜索仍在 L4，下一验收为自然问法、系统/知识包候选和在线权限。 [分类回执](SEARCH_VERIFICATION.md#分类评估与段落融合) |
| 助手取证复验 | 真实 R81 既有 3 题取证均命中，2 题选齐，独立留出 0/4。真实答案的业务正确性审阅、候选扩展和 AI 深度预算继续验收。 [问答回执](ASSISTANT_VERIFICATION.md#冻结题证据召回) |
| Java 异常治理 | 235 个生产文件通过新增门禁，244 个字面错误位置减少至 30 个已登记诊断。V1 恢复 R81 的真实 MySQL 17 项通过。V2 十制品与 11 项测试通过。 [规范与证据](../../technical-design/08-Java工程规范与重构.md#错误编码与恢复语义) |
| 缓存与参考契约 | 真 Redis、MySQL、JWT 和网关复验冷读、L1/L2、失权、Redis 失联回源、跨实例池、429 和两服务 OTLP。现有 2 服务 OpenAPI 兼容门禁通过。下一门禁为知识详情、当前授权和缓存跨实例失效及峰值负载。运行证据 `.runtime/bizatlas-v2/l5-specialty-cache-openapi.log`。 [基础验收](FOUNDATION_VERIFICATION.md#固定发行目录缓存) |
| OCI 制品验证 | `ab68a69` 的 V2 CI 十个 `linux/amd64` 镜像通过制品核验。检查包括运行用户、架构、实际 Java 和 JAR 摘要。运行拓扑、全服务健康及恢复验收继续执行。 [运行入口](LOCAL_RUNTIME.md#容器基础入口) |
| 构拟搜索容量 | 5 千、1 万、5 万项各三版本。每档 16 并发、160 次检索及最新修订隔离通过。全系统长时负载及故障容量另验。 [容量回执](CAPACITY_VERIFICATION.md#三档容量复验) |

## 技术建设进度总览

各项技术等级与分母维护于 [技术栈总账](TECH_STACK.md#等级与统计口径)。下表按业务验收域查看。技术明细、架构能力和服务的数量各有不同口径。

| 建设域 | 当前可核实状态 | 下一验收 |
| --- | --- | --- |
| Java 和工程规范 | 十模块 Reactor、Mapper、架构边界和 SBOM | 逐服务不可变制品和环境回归 |
| DDD 领域 | 知识权威、审核发行、草稿和规划用例已演练 | 扩展词表、正式治理、生产与规划全角色 |
| Spring Cloud 微服务 | 动态参考读路由、独立 JAR、两服务 OCI | 扩展管理写路由，验证跨服务身份及实例失联 |
| 治理与限流 | 双网关主体、目录、全文和模型配额 | 租户、模型实例、任务及动态配置治理 |
| 多级缓存 | 固定目录 L1/L2/MySQL 及异常回源 | 跨实例失效、许可和热点容量 |
| Elasticsearch 与 Lucene | 同版本索引、历史授权查询及同快照对照 | R73 术语及系统成员召回、独立 Rerank、留出和结构条件 |
| 知识图谱 | Neo4j 精确路径和线上重建 | 影响分析、复用、推荐和可视化 |
| RocketMQ 消息驱动 | 治理 Outbox、ES/Neo4j 投影和发布单队列多轮恢复 | 搜索业务回执、跨投影共同水位、多队列长时运行和死信回放 |
| 任务调度 | XXL-JOB 实际对账任务及暂停/重试 | 更多任务种类、并发、断点与审计 |
| 跨存储一致性 | 固定发行对账、租约重复消息实测 | 连续水位、补偿与安全回放 |
| AI 知识工程 | Ollama、SSE、公式、图谱解释、历史、MCP | DeepSeek、一般问答图谱融合、费用及模型工具 |
| 安全及权限 | 真实 Keycloak、失权、JWT scope、权威复核 | 组织账号及完整数据角色迁移 |
| 对象存储与多媒体 | MinIO 原 PNG、精确许可与隔离恢复 | 全量媒体、上传和备份恢复 |
| 日志及链路追踪 | ECS、Gateway/Catalog 跨 HTTP、Loki 成功及故障查询 | HTTP 到 MQ 的 Trace ID、全服务及 Loki 接收端恢复 |
| 监控及可观测性 | Prometheus 指标、Grafana 六面板 | 一致性/消息/模型告警及技术运营入口 |
| 容器化与交付 | 两制品只读根与非 root、CI 独立验证 | 完整制品、环境多样性和灾备 |
| 工程质量与性能 | ArchUnit、Testcontainers、浏览器预览、短时与构拟容量 | 长时、同路径 V1/V2 和业务完整回归 |
| 业务及数据迁移 | R81 35 表恢复及部分角色隔离实测 | 全部页面、增量追平、停写及确认切换 |

[服务及未迁移角色](SERVICE_CATALOG.md) · [逐项验收](TECH_ACCEPTANCE.md) · [前后对比](V1_V2_COMPARISON.md)
