# V2.0 第二阶段技术与业务盘点

第二阶段任务书为《全技术栈落地与分布式业务迁移专项》。盘点以主线 `ecbb6de` 为起点，沿用 [八阶段实施](MIGRATION_PLAN.md) 和 [数据所有权](ARCHITECTURE.md#服务及数据所有权)。基线证据来自提交中的实际代码、Maven 制品、部署入口及原运行回执。新复验单独记入 [进度](PROGRESS_STATE.md)。

成熟度按能力标记。**1** 尚未建设，**2** 到依赖，**3** 到基础设施，**4** 到连接或样例，**5** 实接业务，**6** 该行注明的业务与故障已验，**7** 生产迁移。组合能力分别评级。评为 6 的局部链路仍需覆盖扩围后的实际角色、高可用、资源及恢复。当前各项均处于隔离验收。

## 技术矩阵

| 技术或能力 | 等级 | 实现与验收证据 | 下一项验收 |
| --- | ---: | --- | --- |
| Java 21、Spring Boot 4.0.10、Maven 多模块与 BOM | 6 | `v2/pom.xml` 有十个制品模块。JDK 21 reactor、ArchUnit、SBOM 和受控入口失联已有回执。 [版本和依赖](DEPENDENCY_VERIFICATION.md) | 每个核心服务的独立部署与混部回归 |
| Spring Cloud 2025.1.5、Spring Cloud Alibaba 2025.1.0.0 | 6 | Gateway 使用 Cloud BOM，Alibaba Nacos starter 已实际注册并重连。 [基础实测](FOUNDATION_VERIFICATION.md) · [Alibaba 兼容矩阵](https://sca.aliyun.com/docs/2025.x/overview/version-explain/) | 其余服务按调用链验证 |
| Nacos 3.1.1 服务注册与发现 | 6 | 网关发现目录、搜索、图谱、资源和助手，搜索换端口注册后恢复。 [参考路由](LOCAL_RUNTIME.md#nacos-参考路由) | 多实例、注册中心失联、摘除与重启 |
| Nacos Config | 5 | 网关及目录读取治理配置，启动回执含实际回读。 [基础实测](FOUNDATION_VERIFICATION.md) | 异常配置拒绝、受控刷新、灰度和回滚 |
| Spring Cloud Gateway WebFlux、LoadBalancer | 6 | 参考读路由通过 JWT、动态服务寻址、超时和降级。 [网关实测](FOUNDATION_VERIFICATION.md) · [动态路由](LOCAL_RUNTIME.md#nacos-参考路由) | 管理写路由、实例负载及故障隔离 |
| Keycloak、Spring Security、独立身份服务 | 6／1 | Keycloak 供 OIDC，Gateway 和服务复验令牌，知识权威确认空间授权。真实浏览器校验登录、失权和退出。当前身份签发由 Keycloak 承担。 [浏览器回执](LOCAL_RUNTIME.md#浏览器目录预览) | 组织目录、身份映射覆盖和多实例会话 |
| 服务间调用、细粒度治理 | 5 | Spring HTTP Service Client 用于目录基线，部分服务用短时有界 HTTP。双 Gateway 的 Bucket4j Redis 桶覆盖已验签主体、全文和模型入口。 [共享配额](FOUNDATION_VERIFICATION.md#全文检索与模型入口配额) | 租户、模型实例和任务并发预算与服务身份 |
| Resilience4j、Sentinel | 6／1 | 参考读和目录采用网关 Resilience4j 及统一 503，失联演练已有回执。Sentinel 作为替代，当前一条路由使用一套断路机制。 [读路由](../../../v2/gateway/src/main/java/bizatlas/v2/gateway/ReferenceReadRoutes.java) | 下游慢调用、连接资源隔离与多实例行为 |
| DDD 与六边形架构 | 5 | 知识权威已有应用用例、领域值对象、仓储和边界测试。生产到治理走提交修订契约。完整角色迁移见下表。 [领域模型](DOMAIN_MODEL.md) · [送审实测](SHADOW_VERIFICATION.md#跨服务送审) | 补齐目录、词表、治理、生产与规划用例后复核写权 |
| MySQL 8.4、Flyway、MyBatis-Plus | 6 | R81 35 表由备份恢复并核对。目录及对账独立 Flyway，MyBatis-Plus 与 XML 支持真实权限、治理、生产和规划读写。 [实际对账](SHADOW_VERIFICATION.md#实际对账) · [升级演练](RECONCILIATION_VERIFICATION.md) | 分领域写入所有权、全库增量追平和回滚 |
| Caffeine、Redis、Redisson | 6／6／1 | 目录真实命中 L1、L2、MySQL 及 Redis 失联回源，网关 Redis 共享配额已验。协调目前由 InnoDB 唯一键及租约承担。 [目录缓存](FOUNDATION_VERIFICATION.md#固定发行目录缓存) · [可靠投递](RECONCILIATION_VERIFICATION.md) | 扩展至知识详情、词表、关系和研究包，权威复核撤回及多实例失效 |
| Elasticsearch 9.4.8 | 6 | SmartCN/BM25、快照重建、历史别名、发行增量和撤回用于实际参考知识。R81 2,327 卡。 [检索与故障证据](SEARCH_VERIFICATION.md) | 业务词典、结构字段、混合召回、重排及独立盲测 |
| Apache Lucene 10.3.2 | 5 | `LuceneReferenceSearch` 检索真实目录。独立全文实验使用同一发布快照，对比中文词项、BM25 和词项覆盖。生产全文目前由 Elasticsearch 承担。 [全文实验](SEARCH_VERIFICATION.md#同一全文快照的跨引擎实验) | 评估自定义过滤与词典，复用同一留出指标 |
| Neo4j 5.26 | 6 | 发行投影验证、规则撤回、路径和固定快照对账。PLM 两跳及在线拓扑已验，披露前由 MySQL 核对。 [精确路径及拓扑](GRAPH_VERIFICATION.md) | 规则影响、能力复用、系统推荐与业务可视化 |
| RocketMQ 5.5.1、Outbox | 6 | 对账和治理各有真实事务及投递，发布联动已有 ES／Neo4j 回执。治理批次覆盖部分成功、过期租约及同键重投。对账支持重试、死信和重放。 [任务与消息](RECONCILIATION_VERIFICATION.md) · [发行图谱](GRAPH_VERIFICATION.md#发行拓扑) | 治理消费者的通用回执、连续水位、缓存／质量／AI 投影和完整恢复 |
| XXL-JOB 3.5.0、任务执行 | 6 | Admin 周期触发投递和消费，MySQL 记录实际回执。对账首次投递前可暂停、恢复、取消。 [实际调度及控制](RECONCILIATION_VERIFICATION.md#实际调度) | 重建、导入、AI 评估与批量任务的分片及断点 |
| S3 兼容对象存储 | 6 | S3/local provider 共享原图摘要契约。真实 MinIO 校验授权与 PNG。 [素材](RESOURCE_VERIFICATION.md) | 全量媒体迁移、上传与恢复、许可变化 |
| Spring AI 2.0.3、LangChain4j | 5／1 | Spring AI 已接 Ollama 和 MCP。当前集中使用 Spring AI，保留模型与工具边界。 [AI 回执](ASSISTANT_VERIFICATION.md) | 模型治理、Prompt 版本、成本与质量基准 |
| Ollama、DeepSeek | 5／1 | 隔离 Ollama 验证两种本机模型，DeepSeek 供应商实际业务链路仍在 V1，V2 待移植。 [AI 回执](ASSISTANT_VERIFICATION.md) | 同任务验证真实配置、故障降级、Token 和成本 |
| RAG、Graph RAG | 5／5 | 全文取证、图谱解释、授权复核及公式已接入。图库扩展的实际规划与答复收益待评。 [取证](ASSISTANT_VERIFICATION.md#图谱取证与生成后复查) | 自动答案统一接入图谱多跳和知识包，测完整性 |
| Embedding、Rerank | 5／1 | 本机 Nomic 向量接入目录混合召回，已有名次融合。独立重排器及全文混合链路待实现。 [目录混合](SEARCH_VERIFICATION.md#目录关键词与向量融合) | 全文混合索引、权限与故障降级、跨发行留出评估 |
| MCP、模型 Tool Calling | 5／1 | Spring AI MCP 只读工具接通。确定性公式和路径已有服务入口。 [MCP 实测](ASSISTANT_VERIFICATION.md#mcp-只读工具) | 模型工具调度、调用授权、跨服务审计及外部接入 |
| OpenTelemetry、Micrometer、Prometheus、Grafana、Tempo | 6 | 网关到目录实追踪，可回查 503，Prometheus 有延迟及缓存、连接池指标，Grafana 六面板已回读。 [运行与排障](OBSERVABILITY_VERIFICATION.md) | 从知识发行跨 HTTP、Outbox、MQ 到搜索、图谱和 AI 的 Trace ID 及看板 |
| Loki 与集中日志 | 3 | 共用 Loki 运行，网关产出 ECS 日志。现有回执覆盖结构化输出。 [日志和运行证据](OBSERVABILITY_VERIFICATION.md) | V2 日志入 Loki、敏感字段验证和日志与 Trace ID 联查 |
| Docker、部署入口及运行拓扑 | 6 | Gateway 和目录独立容器以非 root、只读根运行，实际 MySQL 断开与恢复。其余服务有隔离本机进程。 [部署回执](LOCAL_RUNTIME.md#容器基础入口) | 完整不可变制品、独立容量环境、回滚及生产拓扑 |
| Testcontainers、ArchUnit、CI、SBOM | 6 | 对账用真实 MySQL 容器，权威有三类编译边界测试，V1/V2 各自触发。扫描证据按当时依赖范围保存。 [质量门禁](DEPENDENCY_VERIFICATION.md) · [V2 工作流](../../../.github/workflows/bizatlas-v2-ci.yml) | 容器镜像和独立发行物，业务迁移和性能门禁 |

## 服务边界和角色迁移

| 服务或角色任务 | 已覆盖 | 后续业务验收 |
| --- | --- | --- |
| 知识权威、治理、应用权限 | 精确成员、发行头、送审队列和审核读，批准、退回、发布及撤回。源许可、权限和发行在 MySQL 权威端复验 | 正式发布、完整术语词表、知识关系编辑、批量治理、角色/来源管理及实际管理浏览器 |
| Catalog | 冻结模块目录及浏览器预览 | 业务地图、能力树、完整词表、业务系统总览与知识阅读入口 |
| Production | 工作草稿保存，以及跨进程送审绑定精确修订和原图 | 图片上传、导入/导出、研究台、人工建设任务、全部角色写操作与并发冲突 |
| Planning | 项目新建、修订、历史及撤回的隔离实测 | 系统和行业方案页面、知识包、项目角色与真实导入导出 |
| Search、Graph、Resource | 历史发行、增量投影、路径、精确素材和权限回查 | 搜索和图谱完整前端任务，关系业务应用，在线全媒体与回滚 |
| AI、MCP | 参考问答、流式、追问、历史及只读工具的受控验证 | 现有助手页面迁移、外部身份、工具调用及质量/费用指标 |
| Task、Audit、技术运营 | 对账执行器和治理审计记录，Grafana 看板 | 多任务类型、运营角色，聚合现有控制台，敏感动作按服务权限和审计处理 |

本次浏览器实证覆盖目录读者。V1 日常前端和业务库继续承接未迁移功能。图示中的 Identity、Audit、Task 和运营入口按实际职责逐步放量，知识权威与治理共享同一业务事务，根据现有边界用例证据调整。 [浏览器预览](LOCAL_RUNTIME.md#浏览器目录预览) · [领域隔离](SHADOW_VERIFICATION.md)
