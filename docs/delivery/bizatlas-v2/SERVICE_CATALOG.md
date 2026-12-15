# BizAtlas V2 服务与领域模块目录

P1.5 离线脚本沿用回环传输。正式服务目录、部署依赖和权限范围不变。 [P1.5 局部修订复核](P15_REVIEW.md)

P1.4 Assistant 数量过滤、实际状态询问补强，公开状态、接口、依赖和部署拓扑不变。知识草稿仅供离线核验。 [P1.4 业务条件核验](P14_CONDITIONS.md)

P1.3 仅增加离线脚本。回环适配器逐批固定模型身份，身份不符停止发送。产品接口、依赖及部署拓扑不变。 [P1.3 同卡实验](P13_ORACLE.md)

Assistant 候选 BIZATLAS_V2_ASSISTANT_COMPANION_ENABLED 默认 false，依赖业务答点路径。未新增服务、接口、数据库或部署依赖。BGE、Qdrant 与 Ollama 对照独立运行。 [P1 第二阶段](P1_EXPERIMENTS.md)

Projection Reconciliation 新增原生发行周期登记、目标核验与补偿复核。Authority 经单行只读视图提供当前发行元数据。保留旧队列和冻结目录，正式切换待授权。 [调度验收](SCHEDULER_P0.md)

Authority 在已有精确成员内优先筛选 TYPE，Search 合并精确引用的重复检查及解码步骤，原有服务契约及续页权限保持。开头词项覆盖作为独立默认关闭的排序候选。 [实施验证](PERFORMANCE_PLAN.md#第八批--类型前置与精确引用) · [召回对照](SEARCH_VERIFICATION.md#r83-开头词项覆盖对照)

Authority 增加分面行查询、Java 聚合与备用位置准入权重计量。Search 增加默认关闭的重点词去重候选，两服务沿用现有 HTTP 与游标契约。 [Authority 验证](PERFORMANCE_PLAN.md#第七批--分面冷载与缓存准入) · [Search 验证](SEARCH_VERIFICATION.md#r83-重点词去重对照)

第六批分组覆盖网关、发行头、分面、图谱、助手 SSE 和读者授权变更。保持既有接口及服务部署配置。 [第六批分组实测](CAPACITY_VERIFICATION.md#r83-第六批分组容量实测)

Search 和 Authority 保持 HTTP 与游标契约。Authority 新增最近选集命中计数，主缓存 miss 需扣除此项才能估计实际重算。 [第五批验证](PERFORMANCE_PLAN.md#第五批--宽词成员核验与选集复用)

Assistant 普通、流式、保存回合及图谱解释复用本机连接。Authority 每批最多四份问答材料。沿用既有接口、授权、顺序与缺失处理。 [第四批验证](PERFORMANCE_PLAN.md#第四批--助手取证与宽词分段)

Catalog 增加实例级在线 Redis 读退避及绕过计数。Gateway 共享配额与 Authority 授权各自保持原契约。 [第三批验证](PERFORMANCE_PLAN.md#第三批--redis-故障恢复与搜索实测)

Authority 地图响应增加可选 policyEpoch，浏览器网关沿原路透传。无新增接口或权限。 [第二批验证](PERFORMANCE_PLAN.md#第二批--搜索首屏与资源定位)

R83 Catalog 新增模块读取四阶段指标，Authority 优化分页选集内部结构。路由、服务依赖和 HTTP 契约不变。 [首批实施与复验](PERFORMANCE_PLAN.md#首批实施与复验)

以实际 Maven 制品、启动方式和 [HTTP／事件契约](CONTRACTS.md) 盘点。十个 V2 Maven 模块均可单独构建并在隔离环境运行。其中九个有独立进程，另一个为可独立运行的补偿执行器。Gateway、Catalog 有独立 OCI 容器验收，并经 Loki 实测目录排障。其他进程有可运行制品及分项验证。正式切流资格由 [技术验收](TECH_ACCEPTANCE.md) 和 [迁移计划](MIGRATION_PLAN.md) 共同决定。

十个制品的 `linux/amd64` OCI 构建和受限容器内制品摘要均已在 CI 核验。网关和目录另有独立容器中的真实服务读链路和故障恢复证据。 [OCI 回执](LOCAL_RUNTIME.md#容器基础入口)

本机用本轮制品重新核验九个 HTTP 进程就绪和第十个制品的独立对账读取。隔离容器四服务尝试在 Search 启动命令超时，完整容器运行拓扑仍按中间件、写入角色和故障门禁验收。 [本机回执](LOCAL_RUNTIME.md#本轮容器和宿主机复验)

八个 HTTP 服务的条件入口进入运行时 OpenAPI 基线，覆盖 117 个操作。Gateway 已对照验证 20 个参考转发操作。Catalog 的双实例分流实测正常下线、进程退出和换端口重新加入。 [契约](TECH_ACCEPTANCE.md#工程验收集中收尾) · [分流回执](FOUNDATION_VERIFICATION.md#同发行多实例分流与故障摘除)

本批验证 Gateway 慢调用时其他参考服务可继续响应，双 Catalog 经过同一隔离 Redis 回读、断连回源和恢复。Production 起草按当前编辑权限与分域任务权限双重复验。Assistant 历史按当前复算用途和公式引用复验。对账执行器按物理队列等待 Broker 确认再报告已处理数量。完整容器拓扑继续沿资源预检、依赖隔离及长时负载验收。 [批次证据](TECH_ACCEPTANCE.md#六条专线集中验收) · [资源窗口](CAPACITY_VERIFICATION.md#全拓扑采样与两小时混合窗口)

本机目标 Compose 将十个 Java 制品、Web 和必要基础组件作为同候选运行组合。Catalog 与 Authority 副本、观测组件按组启用。镜像和资产使用同次冻结摘要，严格回环依赖由候选专用固定转发承接。各服务按实际就绪、业务读写及故障回执记状态。 [本机资源与必要服务清单](CAPACITY_VERIFICATION.md#本地目标环境与容量验收) · [原扩展拓扑](CAPACITY_VERIFICATION.md#独立-linux-集中验收)

## 服务职责、数据与接口

原生探索批次由 Authority 持有冻结清单、审核模式和具名决定，并以现有 Outbox 交付发行及撤回。Gateway 转发同源会话和原调用人权限，管理端读取审核能力和投影回执后呈现显式确认。 [批次模式与接口](CONTRACTS.md#企业与个人批次审核模式)

知识权威在同一策略快照向能力树返回冻结节点、精确卡片及同发行领域百科。Gateway 转发同源会话，其余领域服务依各自权威路径运行。 [能力树收尾验收](LOCAL_RUNTIME.md#能力树收尾验收)

流程的图、异常及教学由知识权威在发行内读取。Gateway 的浏览器检索复用 Search 的参考路由、配额和精确成员复验。Search 停机时，Authority 仍提供目录和详情。 [业务流程收尾验收](LOCAL_RUNTIME.md#业务流程收尾验收)

Authority 日常 Outbox、Search 的发布与撤回组、Graph 的 Inbox 已用同一浏览器审核单实测。Search 重启后沿原消费组续读。Projection Reconciliation 的两项 XXL-JOB 在写入档自然完成同一 R81 目录请求与持久对账。 [本机续验](TECH_ACCEPTANCE.md#四项切换整改的本机续验)

团队角色及参考空间治理职责由 Authority 保存并审计。Gateway 转交同源会话和授撤命令。Production 分别复核草稿与工作台职责，Authority 依据冻结领域控制审核、发行、撤回和回执重放。助手的多工具证据按同一权威策略修订交付。 [账号契约](CONTRACTS.md#组织账号和应用角色) · [助手契约](CONTRACTS.md#助手自动全文取证)

Authority 在当前发行和授权分面内提供系统及研究包候选，Search 可在隔离环境启用和验证。Assistant 读取规划修订、公式及当前权限，继续由 Planning 持有项目历史。 [搜索验证](SEARCH_VERIFICATION.md#冻结系统与研究包候选) · [助手验证](ASSISTANT_VERIFICATION.md#规划与复算进入对话)

Search 维护同发行、同策略和同模型空间的语义候选及断点回执，Authority 持有当前成员与用途许可。Assistant 在同一回答路径准备证据、复验引用，并用独立试算结果交付金额业务类型。 [语义候选](SEARCH_VERIFICATION.md#r81-全库语义专项对照) · [回答契约](CONTRACTS.md#助手自动全文取证)

| 服务与 Maven 模块 | 限界上下文与职责 | 数据所有权 | 接口与依赖 | 事件生产／消费 |
| --- | --- | --- | --- | --- |
| Gateway `v2/gateway` | 接入、身份验证、路由、保护及隔离浏览器会话 | 无业务库，限流状态在 Caffeine 或专用 Redis 前缀 | `/api/v2/web`、目录、搜索、图谱、资源、权威发行头和助手允许列表。知识管理经显式路由到 Production 和 Authority，知识使用到 Authority。依赖 Keycloak、Nacos 和 V2 业务服务。[网关契约](CONTRACTS.md#本机参考网关) | 不生产或消费业务领域事件 |
| Catalog `v2/catalog-service` | 知识编排。固定发行目录与模块查询 | MySQL 目录投影及来源摘要，可用固定输入重建。词表的完整权威链路仍在知识上下文 | 目录模块详情与候选，供 Gateway 与搜索的 MySQL 基线。缓存固定发行数据，已装载发行的空结果可短时留在本机 | 固定快照导入，后续发行事件接入待验证 |
| Knowledge Authority `v2/knowledge-authority` | 知识中心、关系和来源、治理发行、应用成员权 | 独立 MySQL 影子库。权威事务拥有审核、清单和成员、撤回、策略 epoch、审计和 Outbox | 精确用途和成员、专题地图、流程、正文、历史、冻结发行媒体、设计目录、授权研究包、图谱与公式供给，以及送审、批准、退回、发布和撤回。依赖 Production 的冻结输入。 [知识使用](CONTRACTS.md#浏览器知识使用) · [权威契约](CONTRACTS.md#权威精确成员检查) | 校验并发送发布和撤回事件。隔离维护命令可回放已确认原事件，或按同一 UUID 恢复耗尽的未确认出箱。 [确认与重复消费](RECONCILIATION_VERIFICATION.md#独立验收批次的撤回补发) |
| Production `v2/production-service` | 作者工作草稿、生产修订及工作台 | 独立生产影子库。保存草稿、附件、精确基准、任务及历史，已发行版本和冻结审核副本由 Authority 保存 | 草稿、图片、批量交换、任务和送审交接。新发行基准与任务用当前调用者凭证向 Authority 核对，分域角色按当前授权操作本人任务。 [草稿接口](CONTRACTS.md#生产工作草稿) · [工作台验收](LOCAL_RUNTIME.md#浏览器建设工作台) | 当前走同步送审交接，事件待建设 |
| Planning `v2/planning-service` | 项目选型、方案及修订 | 独立规划影子库拥有项目和方案快照。外部身份绑定及实时空间成员资格交 Authority 核对 | 创建、读取、修订、历史、所属空间选型目录、推荐及精确证据。 [规划接口](CONTRACTS.md#规划与历史修订) | 当前无已验事件 |
| Search `v2/search-service` | 搜索投影与历史召回 | Elasticsearch 全文、模块索引及独立 Lucene。MySQL 权威内容由服务调用复核 | 目录及全文检索依赖 Authority 和 Catalog，分面按精确授权返回当前页摘要。授权目录向量可选百炼 | 独立索引登记声明、完成回执和解码失败，持久化后确认 Broker 位点 |
| Graph `v2/graph-projection` | 知识关系和路径投影 | Neo4j 拓扑、版本和消费信息。边的实际有效性由权威复验 | 路径、重建、状态、消费，读取权威图谱和逐边校验。[图谱接口](CONTRACTS.md#在线图谱) | 发布回执与图谱同事务。撤回通过权威确证后保存失效标记与 Inbox。可启用 Neo4j 治理死信 |
| Resource `v2/resource-projection` | 精确素材读取和存储适配 | 本机或 MinIO 对象及摘要。权威拥有知识引用和许可 | 精确素材 PNG 入口及 CLI。依赖 Authority、S3 或本地对象目录。[素材接口](CONTRACTS.md#在线参考插图) | 当前按登记清单读取，资源事件回执待验证 |
| AI `v2/assistant-service` | 证据选取、对话、Graph RAG、计算、私有记忆和只读参考任务 | 独立会话库拥有会话、记忆世代、个人候选、团队分享指针和执行检查点。项目修订、团队权限、精确知识和公式继续由原权威维护 | 问答、SSE、计算、历史、个人记忆管理、隔离团队分享和参考任务、候选草稿及 STDIO MCP。Spring AI 按任务在独立批准范围调用 DeepSeek 或 OpenAI。 [助手接口](CONTRACTS.md#助手自动全文取证) · [记忆与任务](AI_MEMORY.md#记忆与业务能力闭环) | 当前同步回读，治理订阅待验 |
| Projection Reconciliation `v2/projection-reconciliation` | 独立任务执行器。负责对账请求、调度、投递及结果 | 专用 MySQL，任务、Outbox、Inbox、死信及回执 | CLI `enqueue`、`dispatch`、`consume`、`status` 等及 XXL-JOB handlers。依赖 Elasticsearch、RocketMQ、XXL-JOB Admin | 生产并消费 `ReferenceReconciliationRequested.v1`。 [任务证据](RECONCILIATION_VERIFICATION.md) |

原生探索批次由 Authority 保存审核、候选编号、精确清单、Outbox 和分组件确认。Search 写入 Elasticsearch 的精确发行快照，Graph 写入 Neo4j 拓扑，Catalog 核对同发行 MySQL 和共享 Redis，Resource 核对原件摘要及精确归属。四个独立投影身份沿同一治理主题消费，各自确认业务效果后提交位点。 [批次输入与回执](CONTRACTS.md#rocketmq-事件契约)

## 服务治理、部署与迁移证据

| 服务 | 注册及配置 | 数据访问及缓存 | 服务保护和观测 | 构建部署与隔离验收 | 尚待迁移 |
| --- | --- | --- | --- | --- | --- |
| Gateway | Nacos Discovery/Config 或本机显式地址，目录响应预算支持有界热更新及异常保留 | Caffeine/Redis 桶，浏览器会话保持在网关 | Spring Security、Bucket4j、Resilience4j 起草入口在途隔离、OTLP、ECS 和指标 | 独立 JAR 与非 root OCI。Keycloak 目录预览、跨网关配额和依赖故障通过。 [实测](FOUNDATION_VERIFICATION.md) | 其他管理路由、组织和多实例会话 |
| Catalog | Nacos Discovery/Config 或静态 | MyBatis-Plus Mapper XML，Caffeine L1／Redis L2／MySQL | 同 JWT 复验，Actuator、业务计数、OTLP | 独立 JAR 和 OCI，跨实例回读及 Redis/MySQL 故障恢复通过。 [实测](FOUNDATION_VERIFICATION.md#固定发行目录缓存) | 业务地图、词表、系统总览和全量角色浏览器 |
| Authority | 隔离库与静态地址，专用治理和投递启用开关 | Mapper XML、有界连接池、权威事务、策略修订及 Caffeine 分面选集 | JWT、业务授权、幂等、审计与 Actuator 健康 | 独立 HTTP JAR 与投递 CLI。35 表恢复、探索治理、正式多关系多集合、团队探索发行及权威撤回验收。 [治理回执](LOCAL_RUNTIME.md#正式关系与集合联合复核) | 复杂编排、全角色治理、同次撤回跨投影及全链路追踪 |
| Production | 静态地址、独立库、写入开关 | Mapper XML、工作修订、受控附件和任务 | JWT、实时 Authority 编辑权限、修订、审计和健康检查 | 浏览器保存、导入、送审及任务已验。许可输入经内部 Assistant 生成 E0 候选。 [证据](LOCAL_RUNTIME.md#浏览器知识管理) | 全角色、长时运行及切换 |
| Planning | 静态地址、独立库、写入开关 | Mapper XML、版本化项目快照及 Authority 精确发行 | JWT、当前空间授权、条件更新、Actuator | 个人和团队选型、证据、推荐、修订、知识包和撤权已验。只读独立 Compose 已通过结构校验。 [证据](LOCAL_RUNTIME.md#私人规划知识包) | 全拓扑、容量及切换 |
| Search | Nacos Discovery 或静态，ES 只读密钥与历史别名单独装载 | 读取 ES/Lucene，按块校验 MySQL 权威，Authority 当前许可保护分面缓存 | JWT、网关全文配额、HTTP 有界、健康检查。搜索相关性和容量各留回执 | 独立 JAR、投影 CLI，真实历史查询、重建、撤回和同快照实验。 [证据](SEARCH_VERIFICATION.md) | 持续水位、专业词典、版本化结构字段、真实向量和独立留出提升。 [R81 候选排序](SEARCH_VERIFICATION.md#r81-归一化词项覆盖对照) |
| Graph | Nacos Discovery 或静态，隔离 Neo4j 命名空间 | Neo4j Java Driver、权威读取、静态及线上图谱 | JWT、逐边授权、事务及回查，统一追踪待补 | 独立 JAR、图谱重建与消费 CLI，真实两跳、发布投影和撤回。 [证据](GRAPH_VERIFICATION.md) | 规则影响、跨行业复用、系统推荐和可视化 |
| Resource | Nacos Discovery 或静态，素材摘要和存储环境 | S3 SDK 或本地 provider，原字节校验 | JWT、当前权威二次复验和 HTTP 短预算 | 独立 JAR 与存储 CLI，真实 MinIO、权限及 R81 32 个已登记原图的批量备份和恢复。 [证据](RESOURCE_VERIFICATION.md) | 全媒体、上传、备份恢复和权限覆盖 |
| AI | Nacos Discovery 或静态，DeepSeek、OpenAI 及会话库 | Spring AI 2.0.3、精确权威 HTTP、会话 Mapper | 各供应商独立模型槽、Gateway 配额、外发 scope、凭据和区域、费用硬停、Token、精确卡及图谱回放复核 | 构拟 DeepSeek 旧回执及受控 OpenAI 普通、流式已验，受控多工具可交付已核验的部分证据。 [证据](ASSISTANT_VERIFICATION.md#deepseek-统一运行与候选草稿) | 正式数据用途、账单对账、多工具、并发恢复及答案质量 |
| Reconciliation | XXL-JOB Admin 注册，专用 DB 和 MQ 主题 | Flyway、MyBatis-Plus、持久化回执 | 租约、有界重试、死信、补投审计和任务状态 | 独立 JAR 与 Admin 演练，Testcontainers 升级和真实 ES/MQ 对账。 [证据](RECONCILIATION_VERIFICATION.md) | 多任务类、分片、运行中断点、持续一致性观察 |

Catalog、Search、Graph、Resource、Authority、Assistant、Planning 和 Production 支持受 `openapi.read` 保护的开发采集入口。默认关闭，聚合从隔离进程回读。自动兼容基线已覆盖目录与搜索的参考读取。 [契约](CONTRACTS.md#多服务-openapi)

正式配置仍需把 Gateway 同源与 Keycloak 回调绑定到 `15173`，并让 Authority 投递、Search 和 Graph 消费在写入启用后持续运行和恢复。目前隔离验收由脚本按事件调用各服务的 CLI 核对跨存储水位。正式索引需验证凭据有效期及安全轮换。 [运行与门禁](TECH_ACCEPTANCE.md#正式切换预检)

## 逻辑边界与候选服务

- 知识中心、关系/来源、目录词表、治理和应用许可当前以业务事务和投影界定边界。审核及发行与知识精确版本保留同一 MySQL 权威。
- Identity 登录签发由已实测的 Keycloak 承担。应用成员和许可在知识权威，组织目录及完整账号迁移仍待验收。
- MCP 当前与 AI 共用制品，通过独立 STDIO 模式暴露。Audit 记录由治理和会话核验保存。独立 Audit 服务的边界需随实际存取、保留和检索需求评估。
- 技术运营入口、质量消费者和通用任务中心属于后续候选。现有 Grafana 看板及独立对账执行器提供当前已验能力。 [任务池](MIGRATION_PLAN.md)
