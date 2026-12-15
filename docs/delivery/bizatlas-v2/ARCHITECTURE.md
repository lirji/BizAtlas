# BizAtlas V2.0 分布式架构

P1.5 将首稿、局部修订与独立批准分开，绑定来源索引、输入、首稿和候选。仅限离线对照，不签发线上回答。 [P1.5 局部修订复核](P15_REVIEW.md)

P1.4 延用 Assistant 单据缺证入口，在查询前识别部分直接状态询问。试算、适用原句与证据校验仍独立。条件推理未接入产品。 [P1.4 业务条件核验](P14_CONDITIONS.md)

P1.3 隔离回放将选卡、Java 适用句、候选结论、引用绑定和独立语义判断分开。业务规则、工具试算与个案缺证分别处置，未增加在线服务。 [P1.3 同卡实验](P13_ORACLE.md)

Assistant 可在单轮本机检索内从同一搜索窗口补一张同主题缺失规则或流程卡，四卡预算和 Authority 复验不变。默认关闭。混合召回与本机生成限隔离回放。 [P1 第二阶段](P1_EXPERIMENTS.md)

原生对账在同一 MySQL 中使用 Authority 拥有的单行只读视图，执行器锁定清单、事件、策略代次和全文输入，在独立表记录结果。历史模块对账沿原 MQ 路径。分库前需替换为等价服务契约。 [调度验收](SCHEDULER_P0.md)

Authority 在精确成员求交后按知识类型收窄分面行查询。Search 逐项确认已披露的词法顺序并保留原续页签名，开头词项覆盖仅在对应实验开关启用时加权。 [分面及引用](PERFORMANCE_PLAN.md#第八批--类型前置与精确引用)

Authority 按可见发行成员求交并核对精确版本，再归并分面。缓存仍受原修订、权限、有效期与总权重约束。Search 的重点词去重独立可控，默认关闭，开启只影响焦点评分。 [缓存和排序验证](PERFORMANCE_PLAN.md#第七批--分面冷载与缓存准入)

R83 与增长档共用原有分面授权及选集缓存边界。两档使用不同临时数据库和检索索引。下一步先确认宽词权重及准入分布，再决定是否调整内存分配。 [第六批分组实测](CAPACITY_VERIFICATION.md#r83-第六批分组容量实测)

Search 词法候选按原排序读取精确列值。Authority 在授权事务内按可见清单求交，分面缓存与最近宽词结果共享既有权重预算，均需复核当前策略。 [第五批验证](PERFORMANCE_PLAN.md#第五批--宽词成员核验与选集复用)

在线问答借用 Spring 管理的本机 HTTP 连接，每次携带当前调用者令牌。模型连接独立。Authority 在一次授权快照内合并正文查询，披露前重新取证。 [第四批验证](PERFORMANCE_PLAN.md#第四批--助手取证与宽词分段)

Catalog 连接异常和超时只在本实例影响在线 L2 读取，恢复由一个实际冷读探测。严格预热、撤回删除与限流继续走原路径。 [第三批验证](PERFORMANCE_PLAN.md#第三批--redis-故障恢复与搜索实测)

显式发行的地图和搜索独立授权。浏览器以目录策略修订为下限核对搜索结果，旧版目录使用独立查询键串行重读。 [第二批验证](PERFORMANCE_PLAN.md#第二批--搜索首屏与资源定位)

R83 目录模块在授权和下游操作边界分段计时。Authority 仅在原策略修订内复用引用顺序，每页重新取摘要并复核修订。服务、事务及存储边界保持不变。 [首批实施与复验](PERFORMANCE_PLAN.md#首批实施与复验)

V2.0 承接 R81 的业务知识、权限、历史发行、项目、草稿和助手能力。工程从仓库独立 Maven 根目录 `v2/` 构建，在独立配置、端口和数据库账号下演进。V1.x 继续从 15173 提供日常业务入口。迁移演练使用验证备份。正式流量和数据写权的切换需要独立验收和明确授权。

## 基线与边界

| R81 可核对事实 | 架构判断 |
| --- | --- |
| Java 21、Spring Boot 4.1.3、MyBatis-Plus Mapper XML、Flyway 和 MySQL 8.4 组成单部署应用 | 可沿用模块入口和知识模型。V2 独立管理兼容 BOM与制品 |
| `PolicyFence` 在主库快照结束时比较当前 epoch。影响披露的写操作先持锁，在同一事务写业务及 epoch | 发行、撤回、来源用途和工作空间的业务授权留在同一权威事务内。索引命中均经过权威过滤才能披露 |
| `AtlasRead` 按工作空间、发行、用途和精确版本构造视图；当前目录与历史输入由清单固定 | 搜索、图谱、系统规划和 MCP 消费有范围的版本契约。逻辑服务提取应保留统一权限和历史解释 |
| `SeedData`、`EditorReview` 及发行快照位于出版模块；R1–R80 输入原样通过历史验证 | 初次回填验证清单摘要、关系端点、术语、菜单与资源。草稿和正式审核仍按各自原始状态迁移 |
| `BusinessAssistant` 冻结证据后调用模型，返回前再次核对运行上下文 | AI 适合优先提取模型 I/O。权限复核、答案引用以及确定性输入检查仍应作为完整协议执行 |
| `project_snapshot` 保存选型历史。图片存在草稿和发布视图，来源许可决定下载范围 | 规划可以独立写项目，但依赖精确知识。资源可独立承担读流量，真实可见性随卡片及授权校验 |

[V1 迁移基线](V1_BASELINE.md) · [Java 模块](../../technical-design/08-Java工程规范与重构.md) · [知识及权限 DDL](../../technical-design/sql/V001__read_core.sql) · [R81 实际验收](../bizatlas-v1/DELIVERY_STATUS.md#r81-多领域知识与业务分析)

## 服务及数据所有权

| 逻辑边界 | 权威数据或能力 | 进程演进 |
| --- | --- | --- |
| Gateway | 路由、可信 JWT 校验、入口限流、CORS、请求预算和追踪。无业务库 | 首批独立 WebFlux。公开路由使用显式允许列表 |
| Identity | 登录身份、OAuth2/OIDC 签发及身份标识。应用成员资格和知识用途授权由业务权威处理 | 首批对接发行者与 JWT。账户迁移按稳定主体映射校验 |
| 知识中心与治理 | 知识身份和版本、精确关系、分类词表、来源许可、审核、发行头、撤回、应用成员权和披露 epoch | 首批保持核心写事务。可先推出只读目录，再按受控写权迁移治理用例 |
| Search | Elasticsearch 召回、过滤、同义词、相关性、向量及索引水位 | 首批独立读侧。能按历史发行重建和对比。依赖权威批量校验来披露 |
| Graph | Neo4j 多跳关系、依赖和影响路径，保留原关系身份、版本、方向、条件及来源 | 按重建和路径核验提取，使用 Search 与 Graph 各自游标 |
| AI | 对话和回合、模型调用、Prompt 版本、公式、规则证据、评估及成本记录 | 首批隔离模型 I/O。历史回复、SSE、导出使用原精确引用及当前许可 |
| Resource | 内容摘要、媒体存储和下载读写能力，资源与知识关系由知识中心确认 | 首批独立读流。迁移用同一摘要对照对象存储和旧下载 |
| Production | 研究、导入、草稿及人工确认的作者状态 | 编辑提交跨边界携带工作修订和幂等键。正式审核和发行写入知识核心 |
| Planning | 项目、选择、方案及其快照 | 优先复用原导出契约，可独立承担项目侧写权 |
| Task | 批处理游标、任务执行、租约、重试和补偿。业务对象有自己的最终凭证 | 在有可靠调度任务和实际补偿后独立上线 |
| MCP | 工具协议、调用者身份、只读用途和审计 | 通过边缘适配层复用 Search、Planning 以及核心权威契约 |

实体、Mapper 和领域内部对象随所属边界部署。服务间以版本化接口和事件交换显式稳定标识。共享 Java 模块只沉淀必要协议，网关和投影服务没有核心业务表写权。

[领域模型、统一语言和事件边界](DOMAIN_MODEL.md)

```mermaid
flowchart LR
  Client["知识端、管理端、Open API 与 MCP"] --> Gateway
  Identity["OAuth2/OIDC"] -. "签发与公钥" .-> Gateway
  Gateway --> Core["知识中心与治理"]
  Gateway --> Search
  Gateway --> AI
  Gateway --> Resource
  Core --> Store["MySQL 发行、版本与授权"]
  Store --> Outbox
  Outbox --> MQ["RocketMQ"]
  MQ --> Search["ES 当前及历史投影"]
  MQ --> Graph["Neo4j 关系投影"]
  MQ --> Resource["S3 资源与摘要"]
  Search -->|披露前核对| Core
  Graph -->|路径逐边核对| Core
  AI --> Search
  AI --> Graph
  AI -->|精确引用与授权复核| Core
```

独立浏览器知识管理以 Gateway 承载 OIDC 会话和 CSRF 检查。生产草稿正文、PNG 和许可由 Production 保存。Authority 按同一调用者读取指定工作修订和图片，在自身事务内落冻结审核、发行及撤回。作者审核历史读取保留精确审核和发行引用。 [运行验证](LOCAL_RUNTIME.md#浏览器知识管理)

新发行版本在 Production 仅保存业务精确引用。Production 持原作者凭证向 Authority 批量确认当前参考空间权限和基准，完成远程读取后再校验本地授权。Authority 送审和发行在权威事务中校验精确成员及当前版本。已有历史基准继续由其原生产快照读取。 [工作稿契约](CONTRACTS.md#工作草稿保存演练)

独立浏览器知识使用从 Gateway 进入。Authority 按用途选择探索或正式发行，在同一 MySQL 策略快照中核对精确成员、冻结正文和继承、有效关系、可披露来源、媒体与历史版本，事务完成前复验策略修订。地图研究包的预览和下载调用同一权威授权和适用条件校验，正文继承沿用详情规则。产品设计原型、功能及角色菜单沿同一用途和精确引用读取。Catalog 独立提供固定发行的目录投影。 [知识使用契约](CONTRACTS.md#浏览器知识使用)

账号页的团队管理由 Gateway 传递原登录凭证和幂等命令，Authority 在当前策略事务中办理成员登记、角色授撤和审计。Production 按次复核当前全域草稿资格或工作台领域清单。工作台的 SQL 在分页、详情和修改前限制本人及精确领域。领域内容职责不授予草稿权限。 [组织角色契约](CONTRACTS.md#组织账号和应用角色)

正式联合发行复用 Authority 策略事务和精确清单。提交快照覆盖新关系、复用正式关系的证据及嵌套集合项。独立复核绑定当前快照，发布前重查许可、冻结断言及正式精确端点。事务失败时业务、指针及审计一起回滚。 [联合发行契约](CONTRACTS.md#正式复核与发行演练)

## 关键不变量

Planning 持有项目及历史修订，Authority 持有当前身份绑定、团队授权和探索发行。选型目录、证据与推荐在实际项目空间内解析，使用同一精确发行及当前策略。规划写入及回执重放先复核当前权威权限，再在规划事务中核对本地账号和项目归属。远程检查发生在持有规划库的事务锁之前。 [规划与历史契约](CONTRACTS.md#规划与历史修订)

撤回由 Authority 与 Outbox 同事务提交。Search 持久化精确版本的失效标记，Graph 同事务写撤回与 Inbox，两者完成后分别确认原物理队列的位点。隔离 Broker 如果在数据库确认前已接收事件，原 UUID 补发可复用持久化收件回执，两投影继续推进原消费组。 [业务验收](RECONCILIATION_VERIFICATION.md#独立验收批次的撤回补发)

参考空间治理按冻结审核领域复核实时角色。Production 的工作台和草稿各自校验 Authority 回执。正式清单的新发行跳过已撤回的精确关系与集合依赖。助手多工具调用以当前用户运行。缺失或依赖故障的显式降级仍需按同一权威策略修订检查整份回执。 [角色及授权](CONTRACTS.md#组织账号和应用角色) · [助手](CONTRACTS.md#助手自动全文取证)

团队治理在 Authority 内提交团队自己的冻结目录、精确知识、发行头和审计。参考空间的 RocketMQ 投影承接参考治理。Production 的工作稿和任务分别授权，交付前以原调用者核对同团队模块及精确草稿修订。正式编排的多条关系和多个集合共享独立审批快照、原子发行和读侧撤回约束。 [团队契约](CONTRACTS.md#团队探索审核与发行)

流程图示取原版本正文和冻结教学索引。所有教学依据须在同发行与当前策略下可读。检索候选经过权威过滤。Authority 在同一事务按完整有序成员计算分面，只为当前页返回摘要，Search 用完整顺序和当前修订校验游标。 [契约](CONTRACTS.md#浏览器知识使用)

分面选集在当前身份和空间资格检查后，按精确发行、策略修订、有序候选和筛选条件复用有界 Caffeine 结果。当前页摘要单独读取，披露前在同库复查当前策略修订。发布、来源许可变化、权限调整或撤回推进策略修订，旧缓存键随之失效。Search 分别观测召回、权威调用和分页编排。术语补充召回使用同发行标签、别名和可读知识。 [检索验证](SEARCH_VERIFICATION.md)

隔离启用系统候选时，Search 传递明确的系统检索短语。Authority 用冻结目录与登记研究包生成有界候选，双系统查询在候选上限内各保留优先成员，并和全文候选进入同一分面及权限检查。规划和复算使用原调用者的独立权限。回合保留精确证据，历史回放按当前项目修订访问权、复算用途和公式引用再验。含本地工具私有输入的问题留在本地。 [搜索验证](SEARCH_VERIFICATION.md#冻结系统与研究包候选) · [助手验证](ASSISTANT_VERIFICATION.md#规划与复算进入对话)

能力树和领域百科按探索发行读取。领域词表绑定清单，知识卡保持精确版本，能力分支和领域卡列表在当前策略修订过滤撤回。浏览器保存专题、发行和节点定位，服务端仍按每次读取复核授权。 [契约](CONTRACTS.md#浏览器知识使用)

1. 当前头的切换、审核决定、已发布版本和撤回有同一权威记录。发布或撤回修改业务状态及 Outbox，在一个本地事务内提交。事件按对象修订和事件标识去重消费。
2. 查询用结构化快照标识携带 workspace、channel、sequence、用途和 policy epoch。投影、缓存及已签发身份不能自行确定披露权。权威检查失败时返回受控不可用，后台继续重试和对账。
3. 投影索引的键保存稳定身份及精确版本。按发行固定词表、菜单、关系条件和计算定义。重建切换别名前核对摘要和水位，失败保留旧投影及游标。
4. Redis 和 Caffeine 缓存已授权读模型。对当前头和撤回先核权威状态，历史不可变正文可用独立 TTL。跨租户及历史版本分键，热点合并、限时回源和失效能观测。
5. 用户项目、草稿、工作台及助手历史依其原 ID、权限和版本迁移。旧端切回前核选择的写入者、事件水位及回滚期间的补偿。迁移期间每类业务数据只有一个写入者。
6. 模型调用等待发生在数据库事务外。网关、模型、检索、图谱和回答校验用 W3C Trace Context。日志与追踪不采集模型密钥、完整问题、私密正文及未授权证据。
7. 语义装载续办绑定精确发行、当前策略、模型空间及原费用账本，已派发且结果未知的请求保留预占。助手缺证时交付待补条件，构拟金额由精确规则和 Java 计算，历史披露依据当前调用者的许可。 [专项验证](AI_SPECIALTY.md#r81-全库语义和可信答案)

### 原生探索批次

Authority 冻结审核输入，以权威策略锁串行处理准备、发行和撤回。准备在事务保存点装配完整候选，回滚领域写入后保存精确投影输入及预装事件。目录、搜索、图谱和媒体各自确认真实准备结果。发行重新装配并比对输入，原子提交清单、指针、审计、策略修订和批次出箱。撤回封存该发行的精确披露并将探索头恢复至原有效基准。各服务继续通过当前 Authority 策略核对知识、关系、目录、原图和研究包。 [批次契约](CONTRACTS.md#探索批次预览与审核)

## 提取就绪

Gateway、Assistant 的外部模型出口、资源读流、搜索和图谱投影有清晰入口与可回退的读边界。真实运行负载、团队责任和生产 SLA 仍待测量。治理及知识核心共用事务，拆分前需要证明版本、撤回和多处用途复核能保持当期语义。Planning 和 Production 先补跨边界修订及重放契约。正式迁移批准以同一批次的回放、影子比较和读取权限证据为依据。

## 高级架构能力与实现手册

下表记录当前 V2 实际能力和验收边界。上文领域图描述演进方向，实际独立进程、配置、接口和事件边以 [服务目录](SERVICE_CATALOG.md) 和 [契约](CONTRACTS.md) 为准。模式和算法不进入技术组件计数。八个 HTTP 服务的条件接口进入 OpenAPI 运行基线，Gateway 的参考转发通过路由、下游及权限对照。 [HTTP 契约](CONTRACTS.md#多服务-openapi)

| 能力 | 实际业务和机制 | 实现定位 | 验收及限制 |
| --- | --- | --- | --- |
| DDD 限界上下文、聚合与六边形 | 知识版本、审核决定及发布事务留在权威。作者草稿、项目修订有自身版本和事务。业务规则用精确引用、命令和值对象表达，持久化经仓储端口 | `authority/domain/{ExactKnowledge,ReviewDecision,ReviewRelease}`、`authority/application/{PublishReview,WithdrawReview,GovernanceRepository}`、`production` 和 `planning` 模块 | 送审冻结、独立审核、发布撤回和规划修订实测。全量组织、生产和规划角色持续迁移。 [领域建模](DOMAIN_MODEL.md) · [事务实测](SHADOW_VERIFICATION.md) |
| CQRS 读写分离 | MySQL 治理事务保持权威。固定目录、全文、图谱用独立可重建读模型，返回前复核发行及授权 | `VerifyMembership`、`CatalogLookupCache`、`PublishedKnowledgeSearch`、`GraphApi` | 并行精确发行、撤回、故障关闭已验。持续水位及全面读写覆盖待验。 [搜索](SEARCH_VERIFICATION.md) · [图谱](GRAPH_VERIFICATION.md) |
| 领域事件、Outbox 与事件驱动 | 业务与事件原子提交。租约与重试移交消息，连接中断或确认丢失后沿同一事件键恢复。发送及 Search/Graph 解码均按同版 Schema 自动校验，投影消费再回读权威。未确认消息耗尽时，由受控运维命令在权威库内同事务签记及恢复投递状态 | `PublishReview`、`WithdrawReview`、`GovernanceRelay`、`PublicationProjection`、`GraphProjection` 和 `v2/knowledge-authority/events/` | 真 MQ 发布、过期租约重投及原 UUID 耗尽补投已验。缓存、审计与 AI 的完整业务联动待验。 [消息](RECONCILIATION_VERIFICATION.md) · [图谱](GRAPH_VERIFICATION.md) |
| Saga 与补偿 | 当前对账任务支持补投、回执与按权威快照重建。治理的跨业务写补偿仍为候选设计 | `ReconciliationStore`、`ReconciliationMapper.xml`、索引和图谱重建脚本 | MQ/ES 失联后能续作。尚无完整 Saga 实例、步骤终态或补偿闭环。 [调度和回放](RECONCILIATION_VERIFICATION.md) |
| 多级缓存、穿透/击穿/雪崩防护 | 同键本地冷读合并，有界 Caffeine，Redis TTL 抖动，已装载发行的空结果短时留在 L1。Redis 出错后回 MySQL | `CatalogLookupCache`、`CatalogCacheSettings` | 固定发行目录 L1/L2、空结果 16 并发与回源通过。读取前校验授权。撤回跨实例失效和故障峰值回源待验。 [缓存](FOUNDATION_VERIFICATION.md#固定发行目录缓存) |
| 分布式协调与租约 | `SKIP LOCKED`、唯一业务键、租约令牌与数据库到期时钟约束任务领用和回执 | `GovernanceRelayMapper.xml`、`ReconciliationMapper.xml` | MySQL 构拟到期与真实 Broker 实测通过，失效令牌无法确认。 [出箱](RECONCILIATION_VERIFICATION.md#治理撤回事件投递) |
| 限流、熔断及降级 | 已验签主体派生预算键，目录、全文、模型分桶。共享 Redis CAS 与本地 Caffeine 两种载体。超时、失联返回受控错误 | `CatalogRedisRateLimit`、`ReferenceQuotaSettings`、`ReferenceReadRoutes` | 双网关额度隔离和 429 已验。目录断连 503、响应预算热更新和治理起草在途隔离已验。跨实例模型、租户和其他任务预算待验。 [治理](TECH_ACCEPTANCE.md#nacos-config-实时配置验收) |
| 消费幂等、重试和死信 | 对账及治理分别持久化失败定位。ES 追加声明和回执，Neo4j 在拓扑事务保留发布及撤回的 Inbox。回放从已确认 Outbox 读取原事件 UUID | `ReconciliationStore`、`GovernanceBatchConsumer`、`SearchProjectionJournal`、`GraphGovernanceFailures`、`GovernanceRelay` | 原组跨制品续读、日志写入失败保留位点、恢复后双投影回执已验。共同水位和全业务补偿待验。 [治理死信](RECONCILIATION_VERIFICATION.md#治理死信与权威原事件回放) |
| 索引增量及全量重建 | 标题和正文用仅授权的派生输入。同一政策修订分页、核摘要、隔离索引、核回读后原子切换别名。搜索按发行过滤并批量权威核验 | `rebuild-reference-cards.py`、`knowledge-publication-index.json`、`PublishedKnowledgeSearch` | 日常 R81 的 2,327 卡、并行 R73/R80/R81、单次撤回已验。跨存储全量追平继续推进。 [全文证据](SEARCH_VERIFICATION.md) |
| 图谱同步、路径及推导 | Neo4j 重建拓扑时保留方向、稳定关系、端点版本。逐边回权威查当前许可和条件 | `GraphProjection`、`ProjectionAccess`、`GraphApi` | PLM 精确两跳和在线 2,661 关系实证。多跳影响、推荐及真实任务收益待验。 [图谱证据](GRAPH_VERIFICATION.md) |
| 搜索分词与排名 | V1 MySQL ngram、词表及业务规则。V2 SmartCN、BM25、稳定键平分，独立 Lucene 和 MySQL 同源对照。获准目录可用百炼向量及 RRF | `KnowledgeDiscovery`、`LuceneReferenceSearch`、`ElasticsearchReferenceSearch`、`ReferenceEmbedding` | 冻结留出及长时负载继续验收，专业重排待独立验证。 [搜索实测](SEARCH_VERIFICATION.md) |
| Graph RAG、问答与确定性规则 | 读取精确关系或全文证据。Assistant 可按任务使用 OpenAI 或 DeepSeek。每家生成供应商使用独立在途限额。每次出站前复核明确批准的载荷、地域、凭据和预算，披露前复验引用。单次工具仅执行允许列表中的只读用例，计算由应用执行。工作台提交本次许可材料 | `GraphExplanation`、`ReferenceAnswer`、`AssistantModelRouter`、`AssistantReadTools`、`AssistantDraftCandidateApi` | 图谱、计算和历史已有回执。多工具和独立答案质量继续验收。 [证据](ASSISTANT_VERIFICATION.md) |
| 分布式链路追踪与切换回退 | W3C 上下文贯穿网关与目录 HTTP，OTLP 可回查 503。一次性切换和唯一写入权回退沿隔离验收，已做隔离快照、应用和依赖回放 | `v2/observability/`、Gateway/Catalog YAML、`run-local.py` | 当前实测 HTTP 父子跨度及 Loki 与 Tempo 的目录事件回查。异步消息与全链路、正式发布窗口尚待验。 [追踪](OBSERVABILITY_VERIFICATION.md) · [切换计划](MIGRATION_PLAN.md#切流预演与回退顺序) |
| 已使用的设计模式 | 存储通过统一接口选择本地或 S3，搜索通过 provider 选择 MySQL/ES/Lucene，HTTP 和持久化适配边界由领域端口保护 | `StorageProvider`、`SearchProvider`、`MembershipRepository`、`GovernanceRepository` | 三种搜索提供器和两类存储有真实回执。规则流水按既有业务谓词及用例组织，模式适用性以可读实现为依据。 [搜索](SEARCH_VERIFICATION.md) · [素材](RESOURCE_VERIFICATION.md) |

### 用业务任务阅读实现

1. **发布与撤回。** 从生产草稿保存读起，经跨服务冻结、独立审批和权威同事务 Outbox，再看 RocketMQ 及两个投影。用探查历史和撤回前后的精确引用检查整个边界。 [送审与发布](SHADOW_VERIFICATION.md#跨服务送审) · [出箱与对账](RECONCILIATION_VERIFICATION.md)
2. **查资料与解释。** 从 Gateway 的 JWT scope 和配额进入全文、Neo4j 路径与权威校验，再看助手如何引用或复算。与同快照的选择证据和分词结果一起读。 [搜索契约](CONTRACTS.md#已发布知识检索) · [助手](ASSISTANT_VERIFICATION.md)
3. **部署、观察及排障。** 先看独立运行 profile 和权限范围，随后按指标、响应和 Trace ID 检查 Redis 回源、目录断连及 MQ 重投。 [运行](LOCAL_RUNTIME.md) · [观测](OBSERVABILITY_VERIFICATION.md) · [验收索引](TECH_ACCEPTANCE.md)

### 专项实现学习笔记

| 专项 | 业务起点与代码路径 | 机制、配置、失败与实测 |
| --- | --- | --- |
| 搜索 | 采购或制造人员从自然语言问题查可引用依据。按 `PublishedKnowledgeSearchApi` → `PublishedKnowledgeSearch` → 权威候选校验追踪一次真实请求。 | SmartCN/BM25 与 CJK 段落解决不同查询，RRF 按名次融合。实验从固定全文安装回执取数据，逐题看索引、分词、窗口和名次。80 题对照在 R81 改善，四道独立留出仍未命中。可复盘为什么离线延迟不能作为网页 SLA，以及授权补位为什么在引擎排行之后处理。 [搜索配置与验收](SEARCH_VERIFICATION.md#分类评估与段落融合) |
| 消息与一致性 | 审核通过后沿 `PublishReview` 或 `WithdrawReview` → `GovernanceRelay` → `GovernanceBatchConsumer` → ES/Neo4j。 | 出箱租约绑定原业务事件。先落投影及回执，再等 Broker 确认物理队列位点。图谱消费撤回通过 `knowledge.projection.read` 复核当前权威，失败保留位点。可复盘发送成功而确认超时后的重复投递，以及撤回后为何保留精确墓碑。 [消息与故障](RECONCILIATION_VERIFICATION.md#治理投影逐批确认与恢复) |
| 缓存 | 在 `CatalogLookupCache` 跟随固定发行目录读取。 | Caffeine 合并同进程、同键冷读，Redis 共享存活时间并加抖动，缓存失联后 MySQL 回源。许可由当期权威判定。压测需分别比较 L1、L2、MySQL 查询量与尾延迟，跨实例治理失效另验。可复盘热点、穿透及失权为何要求不同处理。 [配置与读层验证](FOUNDATION_VERIFICATION.md#固定发行目录缓存) |
| 异常与契约 | 对照 `ApiError`、`PublicationHttpErrors` 和 `PublicationProjection`，从相同业务失败读到 HTTP 或 Broker。 | 显式编码与消息资源独立，分类帮助选择状态，现有客户端继续识别原字段。业务拒绝和 IO 校验保留原传播类型。可复盘为什么接口可以返回 503，而后台消费者仍需留下待处理位点。 [模块与质量门禁](../../technical-design/08-Java工程规范与重构.md#错误编码与恢复语义) |

## 独立验收部署形态

本机正式拓扑沿用相同应用和中间件，凭据、数据卷、Realm、主题及入口独立。受控阶段使用四域只读账号。正式启写由同一 V1 停写窗口、最后快照的分域对账、当前候选及身份回执共同约束。Authority、Search 与 Graph 在写入档执行常驻治理，历史与精确投影继续按权威许可披露。 [本机正式运行](../../../v2/runtime/FORMAL.md)

当前 V2 的正式部署及验收目标为 MacBook Pro M1 Max、32 GB 与本机 ARM64 Docker。九个 HTTP 应用、对账执行器、Web 与必要依赖已在 Colima 的隔离 Compose 项目验证。观测与副本按实际业务验收窗口分组。正式运行配置仍须验证入口、身份、独立存储、事件常驻处理和恢复。领域边界、各域权威写入与数据所有权按既有契约执行。V1 在正式切换前持续承担唯一正式写入。 [本地运行边界](CAPACITY_VERIFICATION.md#本地目标环境与容量验收) · [正式门禁](PROGRESS_STATE.md#正式切换门禁统计)

独立 Compose 使用同一权威写入域和契约。候选容器里的 Java 固定转发只连该 Compose 的登记服务，承接既有严格回环端点。双实例专项运行两个 Catalog 和两个 Authority，验证读侧一致性及权限。账目、事件、对象与投影采用独立项目、存储和账号；候选窗口不承接正式数据写入。回执、限额与服务清单见 [本地目标环境](CAPACITY_VERIFICATION.md#本地目标环境与容量验收) 和 [企业部署扩展](CAPACITY_VERIFICATION.md#独立-linux-集中验收)。

AI 精确语义投影由 Search 管理，按模型、模型修订、维度、切片策略和权威水位隔离。向量与 BM25 使用 RRF，候选统一通过精确版本权威校验。OpenAI 文本生成与 Search Embedding 使用独立凭据和许可。 [发布及回退](SEARCH_VERIFICATION.md#ai-专项-r81-检索基线与语义索引)

会话记忆继续由 Assistant 在已有会话库维护，世代栅栏同时约束执行、披露及重放。Search 专用内部词法查询即使调用者持有 Embedding 作用域也保持本地。项目修订与团队成员权各自沿 Planning 和 Authority 的现有权威。 [记忆阶段与边界](AI_MEMORY.md)

个人自动记忆仅组合已确认且有效的精确修订。团队关系只引用个人记录，源修订或删除停止披露，由 Authority 复核团队角色。参考任务沿同一 Assistant 数据库保存计划、步骤、领取租约与无正文回执。任务工具执行在事务外，领取修订约束回执写入，跨策略读取复查精确发行和路径。 [闭环证据](AI_MEMORY.md#记忆与业务能力闭环)

探索批次的审核模式由 Authority 部署配置控制。企业模式复核不同自然人的决定和实时资格。个人模式将冻结提交人、部署指定人员、当前全域管理员及本人确认绑定到同一批次。审核材料和实际决定与冻结清单同库保存，发布沿既有权威事务和事件契约。 [模式与职责](CONTRACTS.md#企业与个人批次审核模式)
