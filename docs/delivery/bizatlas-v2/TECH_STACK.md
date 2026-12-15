# BizAtlas 技术栈与技术资产总账

P1.5 复用 Python 与既有回执，未新增依赖。复算 L3/L4/L5 为 3/36/14，接入 53、实接 50、验收 14、剩余 39。 [P1.5 局部修订复核](P15_REVIEW.md)

P1.4 复用 Java、Python 和同一 R83 快照。复算 L3/L4/L5 仍为 3/36/14，接入 53、实接 50、验收 14、剩余 39。未新增或升级组件。 [P1.4 业务条件核验](P14_CONDITIONS.md)

P1.3 复用 Python、Assistant JAR 和既有私有快照。Codex 盲答仅作研发对照，未增加产品技术或提升等级。复算 L3/L4/L5 为 3/36/14，接入 53、实接 50、验收 14、剩余 39。 [P1.3 同卡实验](P13_ORACLE.md)

P1 第二阶段复算 53 项，L3/L4/L5 为 3/36/14，实接 50、验收 14、余 39。隔离 BGE small zh v1.5、Qdrant 1.19.2 和 Ollama 0.24.0 上的 Qwen3 8B 仅有实验回执，未加入产品依赖或改变产品等级。 [P1 第二阶段](P1_EXPERIMENTS.md)

P1 复用 Python 评测、MySQL、ES SmartCN 与 Neo4j，复算 L3/L4/L5 为 3/36/14，接入 53 项、实接 50 项、验收 14 项、余 39 项。正式 Colima 21 个运行容器中 20 个镜像为 ARM64，xxl-job-admin:3.5.0 为 AMD64。 [P1 同题诊断](AI_SPECIALTY.md#p1-同题检索与答点诊断)

P0 沿用 XXL-JOB 3.5.0、MySQL 8.4.11、Flyway、Elasticsearch、Docker 和宿主 Python。ARM64 Temurin 17 只作隔离对照。明细 L3/L4/L5 分别为 3/36/14，共接入 53 项、实接 50 项、验收 14 项、余 39 项。消息与任务 2 项均为 L4，未新增依赖或提升等级。 [调度验收](SCHEDULER_P0.md)

第八批继续用 Java 21、Caffeine、Micrometer、MyBatis、MySQL、Elasticsearch SmartCN 与现有 CI 验证分面和引用读取。冻结预算候选保留隔离证据，活动技术仍接入 53 项、实接 50 项、L5 14 项、待验 39 项。 [性能验证](PERFORMANCE_PLAN.md#第八批--类型前置与精确引用) · [排序验证](SEARCH_VERIFICATION.md#r83-开头词项覆盖对照)

第七批沿用 Caffeine、Micrometer、MySQL、MyBatis 和 Elasticsearch SmartCN，增加 Authority 冷载准入与分段指标、Search 候选排序开关。依赖、锁文件、表结构和正式拓扑沿当前基线。按明细核对仍为接入 53 项、实接 50 项、L5 14 项、待验 39 项。 [分面验证](PERFORMANCE_PLAN.md#第七批--分面冷载与缓存准入) · [排序验证](SEARCH_VERIFICATION.md#r83-重点词去重对照)

第六批在同一技术版本上复验 Gateway、Search、Authority、Graph、Assistant、MySQL、Elasticsearch、Neo4j 和 Caffeine。未新增依赖，L3 3 项、L4 36 项、L5 14 项，共接入 53 项、实接 50 项、验收 14 项、待验 39 项。分组结果不提升等级。 [第六批分组实测](CAPACITY_VERIFICATION.md#r83-第六批分组容量实测)

第五批沿用 Caffeine、MyBatis、MySQL 和 Elasticsearch，无新增依赖、索引迁移或部署参数。按明细复算 L3 为 3 项、L4 为 36 项、L5 为 14 项，共 53 项接入、50 项实接、14 项验收、39 项待验。 [第五批验证](PERFORMANCE_PLAN.md#第五批--宽词成员核验与选集复用)

第四批沿用 JDK 21 HttpClient、Spring、Micrometer、MyBatis 和 MySQL。按明细复算 L3 共 3 项、L4 共 36 项、L5 共 14 项。合计 53 项接入、50 项实接、14 项验收、39 项待验。版本和等级不变。 [第四批验证](PERFORMANCE_PLAN.md#第四批--助手取证与宽词分段)

第三批沿用 Redis、Lettuce、Hikari 和 Micrometer。Gateway 参数对照未推广。53 项接入、50 项实接、14 项 L5、39 项待验，等级和版本不变。 [第三批验证](PERFORMANCE_PLAN.md#第三批--redis-故障恢复与搜索实测)

第二批沿用 React Query 和 Authority 事务，未增减技术单元。分配与请求时序实验不提升容量等级。 [第二批验证](PERFORMANCE_PLAN.md#第二批--搜索首屏与资源定位)

R83 读性能首批沿用 Micrometer、Caffeine、Redis 和 MySQL。按技术明细复算 L3 为 3、L4 为 36、L5 为 14，53 项已接入、50 项实接、39 项待验，无依赖、版本或分级变动。 [首批实施与复验](PERFORMANCE_PLAN.md#首批实施与复验)

核对基线为 V1 日常 R81 (`8d60cca`) 与 V2 L5 专项起点 `6840fd7` 及本轮运行证据。V2 技术等级按实际验收范围编辑。版本优先取解析后的依赖、前端锁文件及运行回执。共享开发基座、CI 和本机运行的版本有差异时随行注明。空缺版本以 `—` 表示。模式及脚本的适用版本见源码、契约或制品。最终切流条件见 [迁移计划](MIGRATION_PLAN.md)。

V2 界面四阶段沿用当前锁定的 React、Ant Design、TanStack Query、React Router、Vite 与 Playwright，覆盖样板、12 种知识类型、核心探索和工作台。真实样本、图像摘要、精确历史、授权及草稿保护均记录在相应浏览器回执。技术等级与总体统计沿用原验收口径。 [UI 实测](../../design-system/检查与验收.md#v2-工作台验收)

正式切换预检沿现有 52 个单元核对，L5 仍为 14 项。本轮回验两库灾备、四域正迁、21 容器及 32 个原图。正式入口与身份、连续消息及投影、跨域无损回退沿必要门禁验证，高级性能和质量继续按各技术行维护。 [切换预检](TECH_ACCEPTANCE.md#正式切换预检) · [必要门禁](PROGRESS_STATE.md#正式切换门禁统计)

## 等级与统计口径

| 等级 | 判定 |
| --- | --- |
| L0 | 尚未建设 |
| L1 | 依赖或基础配置已引入 |
| L2 | 基础设施已启动 |
| L3 | 连接及基础调用通过 |
| L4 | 已承担可指认的实际业务职责 |
| L5 | 在所列范围完成改造，必要的功能、权限、异常、性能与恢复验收通过。业务运行以本地目标环境验收并标注范围，工程工具按自身执行和失败用例验收 |
| L6 | 对应范围已正式运行并持续监控，V2 在门禁通过、正式迁移后承接 `15173` 日常入口 |

每条新增 L5 回执登记 Git 候选及制品标识、实际主机与 Docker/架构、运行服务及实例、数据和角色、实测指标、故障和恢复、日期与证据入口。企业级部署扩展保留独立的范围与状态。以明细表的维护单元计数。共同交付且共用验收的组件可合为一行，例如 Redis 和它的实际客户端。各行只计一次，在 V1 的运行状态单列。高级能力、服务目录和选型备选仅作为交叉引用。规划覆盖明细表全部行。已采用以 L1 及以上计，已接依赖或配置也是 L1 及以上，L1 单独表示当前只达到这一层。连接或等价基础能力、真实业务、完整验收分别按 L3+、L4+、L5+ 累计。待办含 L0 至 L4，替代、延后未立项及不适用项见独立表。

<!-- technology-summary:start -->
| 指标 | 数量 | 口径 |
| --- | ---: | --- |
| 计划维护单元 | 53 | 技术明细行 |
| 实际采用、已引入依赖或配置 | 53 | L1+，其中仅 L1 为 0 |
| 连接已验 | 53 | L3+，OpenAI 为本机受控协议验证 |
| 真实业务或工程职责已接入 | 50 | L4+ |
| 完整改造已验 | 14 | L5+ |
| V2 正式运行 | 0 | L6 |
| 尚未建设 | 0 | L0 |
| 被替代或取消 | 7 | 替代 6，取消 1，独立于分母 |
| 当前待验或待建设 | 39 | L0–L4，明细逐行记录限制与后续 |

| 分类 | L0 | L1 | L2 | L3 | L4 | L5 | L6 | 合计 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Java 与工程 | 0 | 0 | 0 | 0 | 3 | 3 | 0 | 6 |
| 微服务治理 | 0 | 0 | 0 | 0 | 6 | 2 | 0 | 8 |
| 数据与缓存 | 0 | 0 | 0 | 0 | 5 | 1 | 0 | 6 |
| 搜索与图谱 | 0 | 0 | 0 | 0 | 3 | 0 | 0 | 3 |
| 消息与任务 | 0 | 0 | 0 | 0 | 2 | 0 | 0 | 2 |
| 身份与资源 | 0 | 0 | 0 | 0 | 2 | 1 | 0 | 3 |
| AI 与工具 | 0 | 0 | 0 | 3 | 3 | 1 | 0 | 7 |
| 可观测性 | 0 | 0 | 0 | 0 | 7 | 0 | 0 | 7 |
| 前端与部署 | 0 | 0 | 0 | 0 | 3 | 1 | 0 | 4 |
| 测试与交付 | 0 | 0 | 0 | 0 | 2 | 5 | 0 | 7 |
| 合计 | 0 | 0 | 0 | 3 | 36 | 14 | 0 | 53 |
<!-- technology-summary:end -->

历史分母从 54 项（L3 一项、L4 四十七项、L5 六项）调整为 52 项。本轮加入 OpenAI，当前维护 53 项，其中 L5 继续为 14 项。Ollama 和本机独立重排从活跃分母移出，百炼目录向量替代原 Nomic 对应维护行。Flyway 逐库验证达到 L5。正式运行继续沿本地拓扑、容量及全部切换门禁。 [逐库验收](TECH_ACCEPTANCE.md#flyway-逐库迁移与回读)

图片替换已验证 MySQL 快照、并发写和许可冲突。当前本机 R81 登记的 PNG 原件已通过独立桶恢复、同源权限复验及存储中断恢复，S3 / MinIO / AWS SDK v2 达到本地 PNG 业务范围 L5。 [媒体验收](RESOURCE_VERIFICATION.md#本机隔离恢复后的-png-权限与可用性)

R82 新增原生送审、保存点装配、原子清单与批次 Outbox，已正式发行。R83 沿用 MySQL 8.4.11、RocketMQ 5.5.1、Elasticsearch 9.4.8、Neo4j 5.26.34、Redis 7.4.12 及 Resource 原件完成隔离连续发行。该知识批次沿用既有技术统计。RocketMQ 客户端的传递依赖继续使用 Okio 3.18.1，与 OkHttp 5.5.0 和 OTLP 导出保持兼容。 [R82 正式发行](KNOWLEDGE_R82.md#正式-r82-发行回执) · [R83 运行回执](KNOWLEDGE_R83.md)

知识版本修订补齐 MySQL 和 MyBatis 的双库精确基准、幂等、竞争发行，及 HTTP 客户端完整响应超时和依赖恢复证据。等级继续按各单元容量及运行拓扑验收。 [修订验收](LOCAL_RUNTIME.md#从已发行知识起草)

行业解决方案和系统规划补齐真实同源、精确方案读取、受控研究包导出、项目选型、权限隔离及并发修订证据。 [行业方案](LOCAL_RUNTIME.md#浏览器行业解决方案) · [规划验收](LOCAL_RUNTIME.md#浏览器系统规划)

规划推荐使用同一套已验证的确定性规则，验证了 V1 对照、权威精确索引、当前授权及撤回、同源 CSRF 和项目表单的显式保存。完整团队路径和长时容量继续沿既有门禁验证。 [规划验收](LOCAL_RUNTIME.md#浏览器系统规划)

会话历史补齐 MySQL 改名审计回滚、同源授权、同键回合重放、撤回隐蔽及重启恢复证据。会话本机续问仅验证真实调用与持久化，答案质量和切换门禁仍按既有指标验收。 [会话验收](ASSISTANT_VERIFICATION.md#v2-浏览器会话历史)

批量导入补齐既有 JSON Schema、MyBatis、MySQL 单项事务、幂等恢复、同源 CSRF 及撤权后导出拒绝的证据。长期批量负载与多实例恢复继续按技术单元验收。 [批量验收](LOCAL_RUNTIME.md#浏览器批量导入导出)

建设工作台补齐 MySQL 任务与审计原子提交、MyBatis CAS、Gateway 同源 CSRF 和 Authority 精确验收的真实回执。跨实例容量及正式门禁沿现有验收标准。 [工作台验收](LOCAL_RUNTIME.md#浏览器建设工作台)

知识生产追加实际本机 Ollama、输入许可、模型有界、事务外等待及权限复验。真实生成后的 E0 草稿已经过人工送审冻结。助手回合转任务另核对了跨服务精准授权和等待期间撤权，跨实例容量仍沿既有门禁验收。 [本机起草验收](LOCAL_RUNTIME.md#浏览器本机起草)

助手浏览器验证了 UTF-8 SSE、会话执行权与取消的提交竞争、原模型配额、CSRF 和隔离 R81 真实 Ollama。业务答案质量、跨节点中断延迟和平台容量沿原口径验收。 [浏览器生成与停止](ASSISTANT_VERIFICATION.md#v2-浏览器生成与停止)

V2 首页与全局搜索补齐真实浏览器目录、当前授权的 Elasticsearch 结果、MySQL 冻结术语、多分面及游标失效恢复。搜索独立题、业务语义和在线尾延迟沿原口径验收。 [首页与搜索验收](LOCAL_RUNTIME.md#浏览器首页全局搜索与术语)

MCP SDK、Neo4j、Elasticsearch、MySQL、HTTP 客户端及 JSON 契约补充了实际 STDIO 注册、精确授权读取、全文分页隔离、撤回和服务重启的回执。实际在线发行、独立搜索质量与平台负载沿现有口径验收。 [MCP 实测](ASSISTANT_VERIFICATION.md#mcp-只读工具)

账号目录与参考空间读者管理补充 Keycloak、MySQL 策略事务、Spring Security、Gateway、CSRF 和 Resource 精确权限复验的实际证据。完整团队授权和跨实例再按平台门禁验收。 [账号验收](LOCAL_RUNTIME.md#浏览器账号与参考空间权限)

切换整改补录 Keycloak 原账号绑定、同一会话撤权、RocketMQ 常驻治理、Elasticsearch 与 Neo4j 续读、XXL-JOB 自然对账及 OCI 平台清单的隔离实测。保持既有 14/52 项 L5，实际正式迁移及持续建设范围见对应门禁。 [本机续验](TECH_ACCEPTANCE.md#四项切换整改的本机续验)

团队账号补齐实际 Keycloak 作用域、Gateway 同源命令、MyBatis 分页、MySQL 幂等审计和 Production 同令牌失权。后续按全角色、跨实例与容量条件验收。 [团队角色验收](LOCAL_RUNTIME.md#组织账号与-production-授权)

隔离 MySQL 增加了正式关系、集合与卡片的原子提交、证据变更后的审批失效及审计失败回滚证据。历史来源正式撤回已核同 UUID 续投、原位点确认与跨存储重启回读。百炼目录增加实际构拟索引、模型配置摘要、768 维拒绝及回退。专业 `qwen3-rerank` 取得完整构拟候选对照，暂未启用。DeepSeek 增加构拟业务规则、精确引用、SSE 和实例 RSS 证据。实际资料外传、真实留出、在线正式撤回和目标部署继续沿原等级条件验收。 [正式治理](LOCAL_RUNTIME.md#正式关系与集合联合复核) · [撤回回执](RECONCILIATION_VERIFICATION.md#正式联合发行撤回的跨投影回执) · [搜索](SEARCH_VERIFICATION.md#百炼构拟目录版本隔离) · [助手](ASSISTANT_VERIFICATION.md#构拟业务题与资源采样)

## 技术栈明细

产品闭环续批核对原 52 项的依赖、配置、业务职责及剩余验收。52 项已接入，50 项承担实际职责，7 项保留 L5。Authority 复用 Caffeine 缓存精确分面选集，Micrometer 记录候选、分面和当前页摘要各阶段。团队审核、模块发行及任务验收通过 Authority 和 Production 独立事务协作。助手保存同回合的精确卡片和有向关系，受控图谱回放与真实合成 DeepSeek 生成通过。真实业务验收、整套目标拓扑及持续故障演练仍沿各单元门禁。 [本批证据](TECH_ACCEPTANCE.md#产品闭环续批验证)

产品建设批次按同一 52 项口径复核，52 项已验证接入，50 项承担实际职责，L5 仍为 7 项。MySQL、MyBatis、Gateway、Keycloak、Spring Security 新增分域工作台和正式嵌套集合证据。Elasticsearch 与 HTTP 客户端新增同快照 P95 和回执字节数。Spring AI 新增多工具安全降级受控验证，OpenAPI 回读新增可选参数。Flyway 与 Testcontainers 回归通过原四项迁移。Redis、Caffeine、OpenTelemetry 和双网关配额复验通过。本批 10 个 ARM64 OCI 制品均已在容器内核对 Java 及 JAR 摘要。各技术的独立缺口仍由明细表末列维护。 [本批验收](TECH_ACCEPTANCE.md#产品建设批次验证)


收尾复核覆盖全部 52 项，分级为 L5 七项、L4 四十三项及 L3 两项。此次技术证据扩展到领域权限的真实双库、Keycloak/Gateway 调用、条件写入的 OpenAPI 描述，以及在线撤回的 RocketMQ、Outbox、Elasticsearch 和 Neo4j 共同水位。Spring AI 多工具使用受控模型验证选择和边界。逐项的完整验收条件继续由本表末列维护，已取得的新证据见 [集中验收](TECH_ACCEPTANCE.md#收尾验收证据)。

上轮 54 项基础接入、53 项实际职责和 6 项 L5 属历史统计。保留治理、规划、搜索及助手证据，按本轮统计和服务路径核对当前状态。 [业务矩阵](PROGRESS_STATE.md#产品业务迁移统计)

能力树收尾补充 React、TypeScript、Ant Design、TanStack Query、React Router、Playwright、Keycloak、Gateway、MyBatis 和 MySQL 的业务回执。范围为隔离发行、筛选与焦点、精确历史、撤回、失权和依赖恢复。各维护单元继续按原行列出的全角色、依赖拓扑及容量验收，统计为 L3 一项、L4 四十七项、L5 六项。 [能力树收尾验收](LOCAL_RUNTIME.md#能力树收尾验收)

业务流程补充 Gateway、Keycloak、Elasticsearch、MySQL、MyBatis 和 Playwright 的同发行搜索到流程、历史和故障恢复证据。Search 与 Authority 的故障边界以及流程和依赖撤回均已实测，相关性、长时容量及正式联调继续适用原有等级条件。 [流程验收](LOCAL_RUNTIME.md#业务流程收尾验收)

集中验收新增 OpenAPI / springdoc 和 Spring Cloud LoadBalancer L5。八个实际服务覆盖 105 路径和 117 操作，网关 20 条参考路由核对方法、目标、完整 scope 和身份头清除。业务相关性、生产启用及容量沿各自门禁验收。 [运行证据](TECH_ACCEPTANCE.md#工程验收集中收尾)

记忆与上下文批次在 Assistant 制品中统一使用 Spring AI 已引入的 Swagger Jakarta 注解 2.2.38。CI 曾加载 OpenAI SDK 间接引入的旧版同名类，导致 OpenAPI 生成缺少 `Schema.$dynamicRef()`。Assistant JAR 已核对仅保留 Jakarta 注解，Springdoc 与 OpenAI SDK 版本保持原依赖锁定。 [记忆工程验收](AI_MEMORY.md)

六条专线补齐目标环境预检、真实网关慢依赖和故障恢复、双实例缓存持续样本、目录对账物理队列确认、双系统知识包候选、授权续页诊断和当前任务/公式权限。按原完整门槛维持 L3 两项、L4 四十项、L5 十项。当前逐项缺口继续由末列维护。 [集中验收证据](TECH_ACCEPTANCE.md#六条专线集中验收)

代码和配置路径均相对仓库根。应用内配置常位于对应模块的 `src/main/resources/application.yml`，`模块 application.yml` 为其简称。V2 技术状态由源码和验收交叉确认。

| 分类 | 技术 | 实际版本 | V1 | V2 | 等级 | 业务场景 | 所属服务 | 代码位置 | 配置位置 | 验收证据 | 已知问题 | 剩余任务 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Java 与工程 | Java / Temurin | Java 21，本机 21.0.11，容器 21.0.13.1+2 | 日常 JDK 21 | 继承 | L4 | 分布式服务运行与 CLI | JVM 服务 | `v2/*/src/main/java` | `v2/pom.xml`、`v2/runtime/Dockerfile` | [JDK、制品与运行][dependency] · [ARM64 实测](TECH_ACCEPTANCE.md#本地目标验收与签收) | 十个本机 ARM64 运行制品实测 JDK 和容器内 JAR 摘要 | 同一候选全服务业务、运行身份、堆及重启恢复 |
| Java 与工程 | Spring Boot / Spring Framework | V1 Boot 4.1.3，V2 Boot 4.0.10；Framework 两端均为 7.0.11 | 日常单体 | 独立兼容线 | L4 | HTTP、配置、事务和健康检查 | JVM 服务 | `KnowledgeAuthority`、`GatewayApplication` 等 | `backend/pom.xml`、`v2/pom.xml` | [基础与恢复][foundation] | 部分组件只在回环运行 | 全服务拓扑与混部验收 |
| Java 与工程 | Maven / BOM | 本机 3.9.12，V2 十个制品 | 单制品 | 新增独立 reactor | L5 | 锁定依赖并构建全部制品 | Java 构建 | `v2/pom.xml`、十个子 POM | V2 CI、BOM 属性 | [依赖树与架构检查][dependency] · [主线 V2 CI][v2-ci] | 有效版本需要随每次变更重新回读 | 维护独立构建与镜像验收 |
| Java 与工程 | Jackson 3 | V2 3.1.8 | 知识和契约 JSON | 继承 JSON 回执与领域事件 | L5 | 草稿、知识交换、事件和 API 回执 | V1 后端、V2 权威、投影 | `ReviewIntakeApi`、`SearchFacetAuthorityApi`、`PublicationProjection` | 各模块 Boot BOM | [运行契约][contracts] · [旧新 JSON 验收](TECH_ACCEPTANCE.md#剩余工程集中验收) | 两版实际 Authority 复验原请求及新增可选字段，独立拒绝损坏 JSON、非法引用、空布尔值和数组偏移。治理事件及草稿沿各自既有验收 | 后续契约变化继续检查序列化兼容 |
| Java 与工程 | JSON Schema | V1/V2 networknt 3.0.7，Draft 2020-12 | 知识交换运行时校验 | 三类事件在生产发送及消费解码执行 | L4 | 验证精确发行、撤回和对账消息的实际载荷 | Authority、Search、Graph、Task | `EventSchema`、`v2/knowledge-authority/events/`、`v2/projection-reconciliation/events/` | `v2/pom.xml` 与四个调用模块 | [运行校验和原组续读](RECONCILIATION_VERIFICATION.md#治理死信与权威原事件回放) | 已验错误版本正文的失败处置及同一 v1 线格式。跨契约版本兼容及持续混合负载待验 | 对下一版契约独立验收路由、生产消费共存和恢复 |
| Java 与工程 | OpenAPI / springdoc | V1/V2 springdoc 3.2.1、OpenAPI 3.1 | 实际 API 描述 | 八个服务发布描述并聚合，网关参考路由与下游对照 | L5 | 条件治理、规划、任务、草稿、历史及发布态检索均进入基线 | Catalog、Search、Graph、Resource、Authority、Assistant、Planning、Production、Gateway | `v2/scripts/verify-openapi.py`、`v2/contracts/openapi-complete.json` | 各服务启用开关、`openapi.read` scope 与 V2 CI | [八服务和网关实测](TECH_ACCEPTANCE.md#工程验收集中收尾) | 浏览器会话界面沿同源契约单独验收 | 公开契约变化时复验实际启用组合、授权与兼容 |
| 微服务治理 | Spring Cloud / Cloud Alibaba | 2025.1.5 / 2025.1.0.0 | 无独立服务治理 | 新增 | L4 | 路由、服务发现与配置 | Gateway、Catalog、参考服务 | `ReferenceReadRoutes` | `v2/pom.xml`、各模块 `nacos` 配置 | [依赖和实际路由][foundation] | 部分治理写服务仍用静态地址 | 服务身份、写路径和互相隔离 |
| 微服务治理 | Nacos Discovery | 3.1.1 客户端与隔离服务端 | 未用 | 新增 | L4 | Gateway 寻找参考读服务和换端口恢复 | Gateway、Catalog、Search、Graph、Resource、AI | `ReferenceReadRoutes` | `v2/compose.yaml`、模块 application.yml | [参考动态寻址][runtime] · [隔离控制面失联和重启][foundation] | Catalog 双实例故障和控制面恢复已验，证据为本机短时场景 | 在目标拓扑核对所有已注册服务的故障恢复与持续容量 |
| 微服务治理 | Nacos Config | 3.1.1 | 本地配置 | 新增双应用回读及动态安全配置 | L5 | 启动时精确目录快照和运行中网关目录响应预算 | Gateway、Catalog | `NacosCatalogResponseBudget`、`CatalogApplication` | 模块 YAML 的 `spring.config.import`、Nacos `BIZATLAS_V2/bizatlas-v2-gateway-catalog-budget.properties` | [启动加载式回滚][foundation] · [热更新及控制面恢复](TECH_ACCEPTANCE.md#nacos-config-实时配置验收) | 在途请求保留旧预算，错误或删除保留最近有效配置 | 配置键和控制面升级后按相同故障矩阵复验 |
| 微服务治理 | Gateway / WebFlux / Reactor Netty | Gateway 5.0.5，Reactor Core 3.8.9，Netty HTTP 1.3.9 | 单体入口兼前端代理 | 新增独立网关 | L4 | 精确路由、JWT scope、OIDC 预览、知识管理及降级 | Gateway | `ReferenceReadRoutes`、`GatewaySecurity`、`BrowserPreview`、`BrowserGovernance` | `v2/gateway/src/main/resources/application.yml` | [真实入口][foundation] · [容器预览][runtime] | 管理写入口迁移中 | 全角色浏览器、实例切换与真实负载 |
| 微服务治理 | HTTP Service Client / JDK HttpClient | 随 Spring Framework / Java 21 | HTTP 模型和集成调用 | 新增跨服务调用 | L4 | 目录基线、精确权威复核和内部适配 | Search、Authority、Graph、AI、Resource | `MySqlReferenceSearch`、`PublishedKnowledgeSearch`、`ProjectionAccess` | 各模块依赖地址，`v2/.env.example` | [真实搜索][search] · [跨服务送审][shadow] | 服务身份与异常预算仍有差异 | 慢依赖、身份和统一调用预算 |
| 微服务治理 | Spring Cloud LoadBalancer | 5.0.5 | 无独立寻址 | 新增 | L5 | 参考读路由按 Nacos 注册分流、摘除和换实例 | Gateway | `ReferenceReadRoutes` | `v2/gateway/src/main/resources/application.yml` | [同发行双实例与进程退出][foundation] · [搜索换端口][runtime] | 故障摘除前短暂返回受控 503 | 目标拓扑或发现策略变化后复验分流、失联和恢复 |
| 微服务治理 | Resilience4j | 2.3.0 | 单体故障处理 | 新增 | L4 | 配置路由断路、超时及受控 503 | Gateway | `CatalogRouteProtection`、`ReferenceReadRoutes` | Gateway `resilience4j` 配置 | [断连恢复][foundation] · [慢依赖与熔断](TECH_ACCEPTANCE.md#六条专线集中验收) | 隔离目录、图谱旁路和熔断恢复已验；治理起草写入口回环验证在途拒绝、取消归还许可及幂等重试 | 目标拓扑其他写链路组合及长时资源隔离 |
| 微服务治理 | Bucket4j | 8.15.0 | 单体侧控制 | 新增 | L4 | 主体目录／全文／模型入口限流 | Gateway | `CatalogRouteProtection`、`CatalogRedisRateLimit`、`ReferenceQuotaSettings` | `v2/.env.example`、Gateway YAML | [双 Gateway + Redis][foundation] · [V2 CI][v2-ci] | 现有桶配置沿用至过期 | 租户、上传、任务并发、模型实例预算 |
| 数据与缓存 | MySQL / InnoDB / Connector/J | 8.4.11 本机分域实测，V2 Compose 8.4 标签此前回读 8.4.13，JDBC 26.10.0 | 日常权威库 | 继承并拆分隔离库 | L4 | 发行、许可、规划、草稿和出箱持久化 | Authority、Catalog、Production、Planning、AI、Task | `*Mapper.xml`、`v2/knowledge-authority/migrations/` | 根 Compose、V2 Compose 与各 JDBC | [35 表备份核对][shadow] · [本机分域及八库恢复](TECH_ACCEPTANCE.md#本地目标验收与签收) | 本机调至 1,280 MiB 后四域 61 项逐表及外键核验通过，独立卷八库 189 表恢复缺失 0 行。分域迁移工具显式使用 utf8mb4，MySQL 8.4.11 隔离实例已验证中文注释经旧版错误复现、新版导入和备份恢复往返 | 验收正式增量、完整跨存储灾备和恢复后业务回读 |
| 数据与缓存 | MyBatis-Plus / MyBatis | 3.5.18 / 3.5.19 | Mapper XML | 继承 | L4 | 用例事务的显式查询及更新 | 各持久化服务 | `MembershipMapper.xml`、`GovernanceRelayMapper.xml` 等 | 各模块 POM、Mapper 扫描设置 | [业务事务][shadow] · [对账][events] | 部分业务仅有隔离试验 | 全角色读写并发及性能回归 |
| 数据与缓存 | Flyway | V1 12.4.0，V2 11.14.1 | 日常 Schema | Catalog 与任务分库迁移 | L5 | Catalog V001 冷迁移、任务 V001–V004 升级 | Catalog、Projection Reconciliation | 两模块的 `db/migration/` | 模块 POM、DB 配置 | [逐库迁移](TECH_ACCEPTANCE.md#flyway-逐库迁移与回读) | 权威服务另走受控 SQL | 持续验证后续迁移及新旧制品 |
| 数据与缓存 | HikariCP | V2 7.0.2 | 日常连接池 | 继承 | L4 | 有界数据库连接与活动监测 | 持久化服务 | `AssistantHistoryConfiguration`、Boot 数据源 | 各模块 `spring.datasource.hikari` | [实际连接池指标][obs] | 双 Catalog 独立实验见并行 12 条 SQL，故障组合中原许可的可用性门槛未通过，交付沿原池配置 | 池容量、身份与调度连接余量、目标故障及长时尾延迟 |
| 数据与缓存 | Caffeine | 3.2.4 | 无该多级读链路 | 新增 | L4 | 固定目录 L1、网关本地桶、授权分面选集 | Catalog、Gateway、Authority | `CatalogLookupCache`、`CatalogRouteProtection`、`ReadSearchFacets` | Catalog/Gateway YAML、Authority POM | [L1 命中、同键并发及回源][foundation] · [双实例正式撤回](RECONCILIATION_VERIFICATION.md#正式撤回的双实例缓存和助手回读) | 已装载发行的空结果可短期缓存。两实例已验证同次撤回。固定目录 12,870 项持续样本及回源、恢复通过 | 目标全拓扑的长时混合、容量和故障尾延迟 |
| 数据与缓存 | Redis / Lettuce | Redis 本机 7.4.11、CI 7.4.12；Lettuce 6.8.2.RELEASE | 无该共享缓存与配额 | 新增 | L4 | 目录 L2、双网关共享预算 | Catalog、Gateway | `CatalogLookupCache`、`CatalogRedisRateLimit` | `v2/.env.example`、各模块 YAML、V2 CI | [L2 与故障][foundation] · [双实例持续回验](FOUNDATION_VERIFICATION.md#双实例-redis-超时与恢复尾延迟) · [CI][v2-ci] | 固定目录的持续热点、403 及超时恢复已验 | 目标混合场景中的逐权威复核与跨实例失效 |
| 搜索与图谱 | Elasticsearch / SmartCN | 9.4.8，ES 内嵌 Lucene 10.4.0 | MySQL ngram 及业务规则 | 新增全文投影 | L4 | R81 2,327 张卡、历史别名与增量 | Search | `PublishedKnowledgeSearch`、`PublicationProjection` | `v2/elasticsearch/`、`v2/compose.yaml` | [历史、重建、撤回及同快照][search] · [系统和研究包](SEARCH_VERIFICATION.md#冻结系统与研究包候选) | 默认 BM25 前四历史基线 33/80，R81 留出 0/4。结构化候选完成隔离授权及两系统同时进入前四 | 段落、实体、独立题、实际排序收益与完整 P95 门禁 |
| 搜索与图谱 | 独立 Apache Lucene | 10.3.2 及同版 SmartCN | 未独立使用 | 本机目录提供器和离线全文试验 | L4 | 175 模块查询、同快照排名实验 | Search | `LuceneReferenceSearch`、测试 `ReferenceLuceneExperiment` | `v2/search-service/pom.xml`、模块 YAML | [三发行实验与 80 题对照](SEARCH_VERIFICATION.md#分类评估与段落融合) | 全卡 BM25 的 R73 前四 0/8；段落试验前四 1/8、Recall@75 62.5% | [同快照诊断](SEARCH_VERIFICATION.md#逐查询检索诊断) 后复验 TokenFilter、术语及排序 |
| 搜索与图谱 | Neo4j / Java Driver | Neo4j 5.26.34 LTS，Driver 6.1.0 | 关系由 MySQL 维护 | 新增可重建图投影 | L4 | 精确两跳、发行图谱、撤回及助手关系回放 | Graph、AI | `GraphProjection`、`GraphApi`、`ProjectionAccess`、`ConversationGraph` | `v2/compose.yaml`、Graph YAML | [路径、撤回与对账][graph] | 系统推荐和影响分析尚缺完整业务场景 | 补多跳依赖、规则影响及图谱 UI |
| 消息与任务 | RocketMQ / Java Client | 5.5.1 | 无此事件物理队列 | 新增 | L4 | 发行撤回、目录对账和投影联动 | Authority、Task、Search、Graph | `GovernanceRelay`、`PublicationProjection`、`ReconciliationStore` | MQ 测试依赖、治理主题、模块 YAML | [治理死信与回放](RECONCILIATION_VERIFICATION.md#治理死信与权威原事件回放) · [未确认出箱补投](RECONCILIATION_VERIFICATION.md#未确认出箱耗尽补投) | 原组续读、坏消息隔离、回放与补投通过。目录对账在真实 Broker 复验持久位点 3/3 和依赖失败后重拉。正式撤回的 MySQL 确认补齐，Search 和 Graph 对同 UUID 幂等处理并推进至共同位点。 [撤回补发](RECONCILIATION_VERIFICATION.md#独立验收批次的撤回补发) 长时混合负载和关联订阅待验 | 验收多副本负载、业务对账、缓存与 AI 订阅 |
| 消息与任务 | XXL-JOB | 3.5.0 | 人工建设任务与进程内执行 | 新增 | L4 | 对账调度、分片投递与消费 | Projection Reconciliation | `ReconciliationScheduler`、`ReconciliationStore` | `v2/projection-reconciliation/src/main/resources/application.yml`、`v2/runtime/linux-acceptance.py` | [历史 Admin、注册和回调][events] · [本机单双执行器实测](TECH_ACCEPTANCE.md#本地目标验收与签收) | 真实 MySQL 通过分片领取、租约续办和缩容。单双执行器有 Admin 回调，双执行器故障后缩容，Broker 消费后两条请求均精确对账 | 在线混合负载隔离，接齐重建、导入、质量及补偿的授权入口 |
| 身份与资源 | Keycloak / OAuth2 / OIDC | Keycloak 26.8.2；OAuth2/OIDC 为协议 | 平台本地登录 | 新增独立签发 | L4 | 浏览器登录、PKCE、注销、JWT 权限 | Keycloak、Gateway、Authority | `BrowserPreviewSecurity`、`IdentityBindings` | `v2/compose.yaml`、网关配置、身份绑定迁移 | [真实身份回执][runtime] | 多实例会话和组织目录待验 | 主体迁移、全角色及故障恢复 |
| 身份与资源 | Spring Security | V1 7.1.3，V2 7.0.9 | 平台会话与角色 | OAuth2 客户端、资源服务器及 scope | L4 | 各服务复验 JWT，权威校验空间和用途 | Gateway、业务 HTTP | `GatewaySecurity`、`AuthorityApi`、各应用安全链 | V1/V2 POM、模块 YAML | [认证、失权与授权][foundation] · [权威契约][contracts] | 部分写服务未进统一浏览器链路 | 全角色、跨服务身份和撤回回归 |
| 身份与资源 | S3 / MinIO / AWS SDK v2 | MinIO RELEASE.2025-09-07T16-13-09Z，SDK 2.59.11 | 原有存储方式和 HTTP 原图 | 新增 S3 适配 | L5 | 原图摘要、条件写与受控回读 | Resource | `S3StorageProvider`、`LocalStorageProvider`、`ResourceAccess` | `v2/.env.example`、资源运行配置 | [MinIO 精确原图与撤回][resource] · [本机全拓扑恢复](RESOURCE_VERIFICATION.md#本机隔离恢复后的-png-权限与可用性) | 本机 R81 32 个 PNG 精确回读、新桶恢复、当前权限、失败处置和恢复已验 | 新接入媒体格式和企业对象存储扩展依各自范围验收 |
| AI 与工具 | Spring AI | 2.0.3 | 供应商独立适配 | Assistant 统一 DeepSeek、OpenAI 与 MCP | L4 | 参考问答、候选草稿、工具调度 | AI | `AssistantModel`、`AssistantReadTools`、`McpStdioRuntime` | `v2/pom.xml`、`v2/.env.example` | [适配与运行][ai] | 原有受控验证，OpenAI 已完成实账户隔离小样 | 获准业务样本、成本和恢复演练 |
| AI 与工具 | DeepSeek | Spring AI DeepSeek 2.0.3，已验 `deepseek-flash` | V1 供应商适配 | V2 普通问答与候选草稿默认供应商 | L3 | 参考问答、结构化解释、工作台草稿及只读工具选择 | AI | `DeepSeekAssistantModel`、`AssistantDraftCandidateApi` | `v2/.env.example`、环境凭据和当前 scope | [构拟普通、流式和候选草稿](ASSISTANT_VERIFICATION.md#deepseek-统一运行与候选草稿) | 费用为估算，证据为构拟 | 获准真实业务质量、账单和压力验证 |
| AI 与工具 | OpenAI 生成和 Embedding | Spring AI OpenAI 2.0.3，Java SDK 4.101.0；优先 text-embedding-3-small，可独立比较 large | — | 模型路由和独立 ES 语义投影 | L3 | 复杂问答、设计规划取证、只读工具选择适配及全文语义召回 | Assistant、Search | `AssistantModelRouter`、`OpenAiApprovedTransport`、`SemanticKnowledgeSearch` | 部署授权、`v2/.env.example`、独立模型与索引配置 | [模型和向量工程回执](AI_SPECIALTY.md) | 本机受控普通、流式、并发与预算硬停、失败用量回执及真实 ES 切换通过。后续已取得 OpenAI 实账户小样和真实向量索引回执 | 受现有超时保护的正式链路、全库语义收益、独立质量和费用对账 |
| AI 与工具 | Embedding / 百炼 | `text-embedding-v4`，1024 维 | 无独立向量目录路径 | 按独立用途授权，默认关闭 | L3 | 为目录补充语义召回 | Search | `ReferenceEmbedding`、`ElasticsearchReferenceSearch`、重建脚本 | Search YAML、`DASHSCOPE_API_KEY` | [构拟连通](SEARCH_VERIFICATION.md#百炼目录向量与部署条件) | 已完成单条请求，业务目录及全文尚未实测 | 独立授权后同快照验质量、费用和回退 |
| AI 与工具 | MCP SDK | V2 SDK 2.1.0 | 人工及外部只读调用 | Spring AI STDIO | L5 | V1 八项精确知识工具及 V2 图谱、确定性公式、设计资料、系统建议及项目修订证据；同会话只使用一个令牌，输出成功及拒绝审计 | AI/MCP | `McpStdioRuntime`、`McpAccess`、`KnowledgeMcpTools` | Assistant POM、STDIO 专用令牌与 stderr 审计 | [STDIO 实测与身份审计](ASSISTANT_VERIFICATION.md#mcp-只读工具) | 本 L5 覆盖 STDIO，搜索独立质量沿搜索门禁 | 契约或权限变化时按相同角色与发行复验 |
| AI 与工具 | 模型 Tool Calling / Agent 编排 | Spring AI Tool Calling 2.0.3 | 业务助手由应用编排 | Spring AI 供应商选择，精确只读允许列表 | L4 | 知识检索、图谱路径、确定性计算、规划历史及持久化参考任务 | AI | `AssistantReadTools`、`LocalToolAnswer`、`AssistantTasks`、`AssistantTaskTools` | 工具和任务开关、JWT scope、请求预算及 Assistant V009 | [本地闭环评测](AI_SPECIALTY.md#记忆与业务能力闭环评测) · [任务检查点](AI_MEMORY.md#记忆与业务能力闭环) | 精确答点、结构化退款试算和关系受控回环通过。真实 MySQL 租约及进程重启完成隔离复验 | 新供应商授权后的完整工具闭环、独立答案质量与实际图谱运行 |
| AI 与工具 | SSE 与确定性计算 | SSE 协议，JDK `BigDecimal` | 业务流与公式 | 继承服务契约 | L4 | 模型进度、精确引用及结构化复算 | AI、Authority | `AssistantReadApi`、`ReferenceFormula` | Assistant 路由与公式数据 | [15 项公式、流式与历史][ai] | 复杂规则及完整业务答案覆盖待补 | 规则解释与独立质量评估 |
| 可观测性 | SLF4J / Logback / ECS | 2.0.20 / 1.5.38；ECS 格式 | 应用日志 | 可启用结构化输出 | L4 | 网关故障定位与服务日志关联 | Gateway、Java 应用 | `CatalogLookupCache`、Boot 日志 | `LOGGING_STRUCTURED_FORMAT_CONSOLE` | [ECS 与真实 503][obs] | 敏感字段和平台汇聚需补验 | 日志目录、脱敏与 Trace ID 联查 |
| 可观测性 | Loki | 共享基座 3.7.6，Collector 0.159.0 | 无项目专属链路 | Gateway、Catalog 的 ECS 日志回读 | L4 | 按 Trace ID 查询 R81 目录成功、503 和重启恢复 | Gateway、Catalog、共享基座 | `CatalogApi`、`CatalogRouteProtection`、`v2/observability/logs.yaml` | `v2/observability/compose.yaml` 的 `logs` profile | [实际入库、恢复与 Tempo 关联](OBSERVABILITY_VERIFICATION.md#loki-目录排障) | 当前覆盖两种目录事件，日志接收端失联和长时负载待验 | 加入治理、MQ、任务、AI 并实测持续容量及接收端恢复 |
| 可观测性 | OpenTelemetry / Collector | SDK BOM 1.67.0，Collector 0.159.0 | 无此跨服务追踪 | 新增 | L4 | Gateway 至目录父子跨度和 503 回查 | Gateway、Catalog、指标桥 | Boot OTel starter、`smoke-foundation.py` | `v2/observability/`、各导出开关 | [目录 HTTP][obs] · [知识使用 HTTP](OBSERVABILITY_VERIFICATION.md#知识使用的网关与权威追踪) | 已覆盖目录和权威读取 | 延伸至 Outbox、MQ、检索、图谱、AI |
| 可观测性 | Micrometer | V1 1.17.3，V2 1.16.9 | Actuator 指标 | 新增桥接业务指标 | L4 | HTTP 延迟、缓存层、连接池及搜索分阶段 | Gateway、Catalog、Authority、Search、Assistant | `CatalogLookupCache`、`ReadSearchFacets`、`PublishedKnowledgeSearch`、`AssistantReadApi` | Gateway/Catalog YAML、指标桥 | [Prometheus 实际样本][obs] | 索引、消息与模型成本待补 | 全链路业务指标及基数控制 |
| 可观测性 | Prometheus | 共享 v3.13.1 | 无项目专属看板 | 复用远程写入 | L4 | 请求、缓存、故障和资源指标 | 基座、V2 桥接器 | `v2/observability/metrics.yaml` | 共享观测基座 Compose | [实测查询与 503][obs] | 指标仅部分服务 | 增加跨服务指标与告警验收 |
| 可观测性 | Grafana | 隔离浏览器验收 13.3.2 | 无 V2 看板 | 新增真实看板 | L4 | 统一看请求、延迟、连接及调用图 | 基座、Gateway、Catalog | `v2/observability/request-path-dashboard.json` | 现有 Prometheus 数据源 | [六个面板真实回读][obs] | 尚无完整技术运营入口 | 引用现有控制台并补一致性看板 |
| 可观测性 | Tempo | 共享 3.0.0 | 无此服务链路 | 复用 | L4 | 通过 Trace ID 定位 Gateway 与 Catalog 故障 | 基座 | Gateway/Catalog 插桩 | 基座 Compose、V2 OTLP 配置 | [完整父子 Span][obs] | HTTP 到 MQ 路径待验证 | 消息传播、断链恢复与安全字段 |
| 前端与部署 | React / TypeScript / Ant Design / Design System | React 19.3.1，TS 6.0.3，AntD 6.7.2 | 日常 UI | 复用目录预览及知识管理 | L4 | 用户导航、精确目录、草稿编辑与审核 | Web | `frontend/src/v2-reference-preview.tsx`、`frontend/src/styles/tokens.css` | `frontend/package-lock.json`、主题 | [预览浏览器][runtime] · [设计系统](../../design-system/README.md) | 角色和写页面迁移不足 | 通用设计与完整业务回归 |
| 前端与部署 | TanStack Query / React Router | 5.108.4 / 7.18.7 | 日常导航与请求 | 复用 | L4 | 会话读写状态、失权恢复与页面路由 | Web | `frontend/src/main.tsx`、`v2-reference-preview.tsx` | `frontend/package.json`、锁文件 | [授权和窄屏回归][runtime] | 业务用例页面未齐 | 全角色导航、过期授权和重试契约 |
| 前端与部署 | Node.js / Vite / npm / PostCSS | 本机 Node 24.12.0、npm 11.6.2，Vite 8.4.0，PostCSS 8.5.34 | 日常 Web 构建 | 复用并加预览开关 | L5 | 生成共享 Web 应用与开发代理 | Web、V1 CI | `frontend/vite.config.ts`、`frontend/scripts/` | package/lock、V1 CI Node 24 | [Mac + Docker 锁版制品与同源验证](TECH_ACCEPTANCE.md#本地目标验收与签收) | 冻结 35 个 Web 文件，实测 nginx 静态部署和两个视口各 25 个资源、同源账号 HTTP 200 | 后续 Web 构建或入口变化按同一范围复验 |
| 前端与部署 | Docker / Docker Compose / OCI | 本机 Desktop Engine 29.8.2、Compose 5.5.1，Temurin 固定 digest | MySQL 编排，Java 和 Web 本机 | 独立 Compose | L4 | 依赖隔离、非 root 运行与 JAR 摘要核验 | Runtime | `v2/runtime/Dockerfile`、`build-runtime-image.py` | 根和 `v2` 的 Compose、`.env.example` | [本地 ARM64 制品和运行](TECH_ACCEPTANCE.md#本地目标验收与签收) | CI 有十个 AMD64 制品，独立本机有十个 ARM64 应用制品。XXL-JOB Admin 有固定 amd64 例外 | 必要业务全链、资源限制、灾备及 30–60 分钟混合稳态 |
| 测试与交付 | JUnit Jupiter | 6.0.3 | HTTP、业务测试 | 继承并增加搜索 HTTP 回归 | L5 | 核对后备候选、策略变化及零候选验权 | Search、Authority、测试 | `PublishedKnowledgeSearchTest`、`AuthorityBoundariesTest` | 模块 POM / Surefire | [搜索回归][search] · [CI][v2-ci] | 实际服务仍需另行联调 | 随用例保持回归覆盖 |
| 测试与交付 | Testcontainers MySQL | 2.0.5、MySQL 8.4.11 | V1 CI 独立 MySQL | V2 对账测试新增 | L5 | 从旧 Schema 升级、租约争用与持久化 | Task 测试 | `ReconciliationMysqlTest` | `v2/projection-reconciliation/pom.xml` | [真实容器回执][events] · [CI][v2-ci] | 当前覆盖对账模块 | 扩及核心治理等关键事务 |
| 测试与交付 | ArchUnit | 1.5.1 | 自有工程检查 | 新增边界自动判定 | L5 | 权威层的依赖方向、持久化隔离及 SQL XML | Authority 测试 | `AuthorityBoundariesTest` | 模块 POM、V2 CI | [三项架构门禁][dependency] · [CI][v2-ci] | 当前覆盖权威制品 | 扩充其他领域禁止依赖和契约 |
| 测试与交付 | Playwright / Chromium | 1.65.1；浏览器由该锁版下载 | V1 业务端到端 | 复用 V2 目录预览及知识管理走查 | L4 | 三类身份、真实写入、授权及窄屏 | Web 测试 | `frontend/tests/`、预览演练 | `frontend/playwright.config.ts`、锁文件 | [预览真实浏览器][runtime] | V2 自动回归覆盖范围窄 | 管理、规划、助手与回滚全角色走查 |
| 测试与交付 | Python 评测与容量工具 | V1 CI 3.12，本机 3.14 | 发布、数据和 MCP 验证 | 新增快照、压测和故障工具 | L4 | 三个真实发行排序对照，128 次短测 | Search、交付工具 | `v2/scripts/compare-reference-ranking.py`、`rehearse-*` | CI、`v2/.env.example`、实际隔离输入 | [跨引擎][search] · [容量][capacity] | 独立题可沿同一授权快照诊断至 500 位。缺同路径 V1 长时资源对照 | 独占环境、长时混合和真实故障矩阵 |
| 测试与交付 | CycloneDX / OSV Scanner | Maven 插件 2.9.3，扫描器 2.7.1 | 部分工程检查 | V2 制品依赖清单及扫描 | L5 | 检查 Maven 运行依赖及修补回执 | V2 CI | V2 CI 的 SBOM 与扫描步骤 | `.github/workflows/bizatlas-v2-ci.yml` | [补丁与复扫][dependency] · [CI][v2-ci] | 容器及独立发布物另验 | 镜像和独立中间件清单治理 |
| 测试与交付 | GitHub Actions | 两套工作流，Action 版本见 YAML | 实际 CI | 独立 V2 CI | L5 | 构建、测试、依赖扫描与基础容器回验 | CI | `.github/workflows/` | 两个 workflow YAML | [主线 V2 CI][v2-ci] · [V1 R81 CI][v1] | 正式环境发布门禁仍待建立 | 全链路制品与切换回执门禁 |

## 剩余技术验收分类

2026-12-04 调整以提交 `42192a3` 的 L5 12/52 为起点，逐项覆盖该版 40 个未完成单元。原主阻断是独立可实施 1 项、完整容器拓扑 11 项、两小时负载及容量 15 项、真实资料或独立评审 9 项、外部模型授权 4 项。原 26 项直接环境或容量阻断在本地目标重排。逐行保留具体功能、失败、权限和恢复条件，已收集的旧基线、MCP 的 L5 及构拟证据仍可追溯到 [历史集中验收](TECH_ACCEPTANCE.md#验收阻断解除与技术集中收尾)。

本地首验按每单元一个窗口归属统计。本机直接 1 项、分组 12 项、必要全拓扑 27 项。分组证据适用实际依赖范围，涉及同一候选中跨应用的业务仍在必要全拓扑复验。外部依赖可与窗口要求同时成立。缺少真实资料、独立签收、实际版本或授权时，对应单元仍待验。企业扩展单独记录，硬件剥离与本地分组方式详见 [本地目标环境](CAPACITY_VERIFICATION.md#本地目标环境与容量验收)。

| 技术维护单元 | 原主要阻断 | 本地首验窗口 | 本地必须取得的验收证据 | 仍需的资料、评审、版本或授权 | 企业部署扩展待验 |
| --- | --- | --- | --- | --- | --- |
| Java / Temurin | 完整容器拓扑 | 必要全拓扑 | 十个 ARM64 Java 制品同候选全启，各 JVM 版本、运行身份、堆限额和滚动重启后业务回读 | — | Linux 及其他部署架构 |
| Spring Boot / Spring Framework | 完整容器拓扑 | 必要全拓扑 | 全应用就绪探针、同拓扑业务链、典型失败与恢复、启动及配置兼容 | — | 全栈多机与混部 |
| JSON Schema | 两小时混合负载及容量 | 分组 | 实际下一版事件与 v1 生产消费共存，坏消息隔离和同业务的持续混跑 | 下一实际契约版本 | 120 分钟事件混跑 |
| Spring Cloud / Cloud Alibaba | 完整容器拓扑 | 必要全拓扑 | 已选的发现和静态写路径全清单、调用身份、失败隔离、恢复与授权 | — | 跨节点发现与服务隔离 |
| Nacos Discovery | 两小时混合负载及容量 | 必要全拓扑 | 所有已登记角色、摘除、复归和持续请求，动态配置引用现有独立回执 | — | 集群切换及大并发 |
| Gateway / WebFlux / Reactor Netty | 两小时混合负载及容量 | 必要全拓扑 | 全角色会话、入站写和参考读、依赖实例切换、过期会话、高风险拒绝与尾延迟 | 具名团队及全角色独立签收 | 大并发与集群入口 |
| HTTP Service Client / JDK HttpClient | 完整容器拓扑 | 分组 | 各实际跨应用调用按链覆盖身份、慢依赖、端到端超时、契约结果与恢复，并由正式候选全拓扑回归关键链 | — | 大并发跨节点调用 |
| Resilience4j | 两小时混合负载及容量 | 必要全拓扑 | 所有受保护关键写路由、混合资源隔离、失败后释放并保留业务恢复和幂等 | — | 集群实例和饱和恢复 |
| Bucket4j | 两小时混合负载及容量 | 必要全拓扑 | 目标混跑中核租户、上传、任务、失联和恢复，再开双 Gateway 分组核多实例公平和模型配额 | 真实模型额度与用途需获准 | 生产分布式配额容量 |
| MySQL / InnoDB / Connector/J | 完整容器拓扑 | 必要全拓扑 | 各域对象与历史、事务及写所有权、双方向增量、独立卷灾备到完整业务恢复 | — | 集群容量、多节点与灾备 |
| MyBatis-Plus / MyBatis | 两小时混合负载及容量 | 必要全拓扑 | 各域 Mapper 持久化、跨服务并发与重试、与角色相关的事务及尾延迟 | 真实角色映射和试点结果 | 大规模库负载 |
| HikariCP | 两小时混合负载及容量 | 必要全拓扑 | 所有应用总连接预算及慢 SQL、Redis 超时、任务调度下的等待、释放和尾延迟 | — | 大并发连接竞争 |
| Caffeine | 两小时混合负载及容量 | 分组 | 双应用实例同次授权与撤回、冷热键及回源故障专项，全拓扑混跑回填稳态数据 | — | 大热点及两小时混跑 |
| Redis / Lettuce | 两小时混合负载及容量 | 分组 | 双实例失效、权限收敛、Redis 断连下真实 MySQL 有界回源及恢复，全拓扑确认共同业务水位 | — | 集群容量、HA 与失效 |
| Elasticsearch / SmartCN | 真实资料或独立评审 | 必要全拓扑 | 真实冻结快照、在线授权及撤回、关键词尾延迟、索引回退和同快照 V1 对照 | 独立排序留出 | 五万项与集群索引 |
| 独立 Apache Lucene | 真实资料或独立评审 | 本机直接 | 用同快照产物比较术语、分词和排序，核原质量门槛、相关性能及回退 | 独立排序留出 | 五万项同快照性能 |
| Neo4j / Java Driver | 真实资料或独立评审 | 必要全拓扑 | 真实多跳、影响分析、图谱 UI、发撤回持续共同水位及故障恢复 | 独立业务质量评审 | 图谱集群容量与 HA |
| RocketMQ / Java Client | 两小时混合负载及容量 | 必要全拓扑 | 权威 Outbox 和真实 Broker 发送确认、多实例位点、双投影持续共同水位，重启后原位点追平 | — | 大积压、集群和 HA |
| XXL-JOB | 当前环境独立验收 | 分组 | Admin、真正的业务执行器及其权威依赖，补重建、导入、质量与补偿，实核分片、领取、重试、续办和在线负载隔离 | — | 多节点调度容量 |
| Keycloak / OAuth2 / OIDC | 真实资料或独立评审 | 必要全拓扑 | 真实映射及全角色浏览器，另开双 Gateway 分组核多应用会话、身份服务恢复与原身份回读 | 具名团队主体映射 | 身份集群及 HA |
| Spring Security | 真实资料或独立评审 | 必要全拓扑 | 全角色写、精确历史、当前授权、撤回与跨服务拒绝的同候选回归 | 具名团队主体映射和业务签收 | 多节点大并发授权 |
| S3 / MinIO / AWS SDK v2 | 完整容器拓扑 | 必要全拓扑 | 本轮已达本地 L5，适用 R81 已登记且受控披露的 PNG 原图，已在完整候选复验独立恢复、精确内容、撤权和故障恢复 | 新媒体与其他用途继续核对许可 | 多节点媒体容量和 HA |
| Spring AI | 外部模型授权 | 必要全拓扑 | 受控模型全链路覆盖工具隔离、故障降级，获准窗口验证代表题、实际调用与成本 | 独立评审、真实样本和外部模型授权 | 获准后供应商大并发 |
| DeepSeek | 外部模型授权 | 必要全拓扑 | 获准代表题、真实账单、失败降级、请求预算及会话功能，结合客户端响应与持久一致性 | 独立评审、真实样本和供应商授权 | 获准后供应商大并发 |
| Embedding / 百炼 | 外部模型授权 | 分组 | 限定字段、用途和区域后跑同快照质量与费用、索引指纹、分组恢复及正式候选回退 | 独立评审、真实样本和供应商授权 | 获准后大规模向量索引 |
| 模型 Tool Calling / Agent 编排 | 外部模型授权 | 必要全拓扑 | 综合工具任务的真实选择、精确引用、角色和取消，核执行边界与调用计量 | 独立评审、真实样本和外部模型授权 | 获准后大并发工具链 |
| SSE 与确定性计算 | 真实资料或独立评审 | 必要全拓扑 | 复杂规则、断流和恢复、稳定负载、历史一致性与当前许可 | 复杂规则独立评分 | 大规模流式负载 |
| SLF4J / Logback / ECS | 完整容器拓扑 | 分组 | 治理、消息、任务、助手实际事件逐链汇聚和脱敏，按 Trace ID 联查及故障恢复 | — | 大规模日志聚合 |
| Loki | 两小时混合负载及容量 | 分组 | 治理、消息、任务与助手日志按组汇聚，断链恢复及持续日志容量 | — | 长窗口留存、容量和 HA |
| OpenTelemetry / Collector | 完整容器拓扑 | 分组 | 按链复验 HTTP、Outbox、消息、索引、图谱与助手 Span，断链恢复及安全字段 | — | 多节点采集与吞吐 |
| Micrometer | 两小时混合负载及容量 | 必要全拓扑 | 全拓扑混跑采集 JVM、连接池和业务指标，再分组核模型成本、有限基数和观测恢复 | 真实模型计量需获准 | 跨节点大规模指标 |
| Prometheus | 两小时混合负载及容量 | 分组 | 观察本地稳态候选实际业务指标，持续抓取、故障告警及恢复 | — | 长窗口及集群抓取 |
| Grafana | 完整容器拓扑 | 分组 | 实际指标、共同位点和恢复回读可查询，按业务与观测的同一时间窗口复验看板 | — | 多集群看板及权限 |
| Tempo | 完整容器拓扑 | 分组 | 真实 HTTP 到消息的 Span、传播、安全字段和故障恢复 | — | 多节点观测容量 |
| React / TypeScript / Ant Design / Design System | 真实资料或独立评审 | 必要全拓扑 | 同一候选各角色、知识任务和系统 UI 的正式浏览器回归 | 独立角色和业务签收 | — |
| TanStack Query / React Router | 真实资料或独立评审 | 必要全拓扑 | 各角色授权过期、重授权、失败重试、历史深链和真实入口导航 | 独立角色和业务签收 | — |
| Node.js / Vite / npm / PostCSS | 完整容器拓扑 | 必要全拓扑 | 锁版独立 Web 制品、静态部署、同源及资源浏览器回读。本轮已在 Mac + Docker 通过 L5 | — | 其他架构制品 |
| Docker / Docker Compose / OCI | 两小时混合负载及容量 | 必要全拓扑 | 本地 ARM64 冻结制品、必要服务、硬限额、混合运行及同机异项目灾备 | — | 专用 Linux、28 容器、120 分钟及 HA |
| Playwright / Chromium | 真实资料或独立评审 | 必要全拓扑 | 当前正式候选完整业务、角色、恢复和回退浏览器回归 | 真实角色签收 | — |
| Python 评测与容量工具 | 两小时混合负载及容量 | 必要全拓扑 | 本地长时采样、故障矩阵和同路径 V1 对照，评测工具实际读取冻结独立输入 | 独立评测输入 | 五万项、大并发及 120 分钟采样 |

原主类为「完整容器拓扑」的 11 项解除专用服务器约束，实际链路仍按本地必要拓扑或分组完成。原主类为「两小时混合负载及容量」的 15 项改按本地稳态与增长样本取证，依赖真实下一版契约或外部许可的行继续保留。企业级 28 容器同时运行、专用 Linux、大并发、120 分钟、五万知识容量、集群 HA 和其他架构验收均登记为部署扩展待验，适用于相关组件后的整体部署证明。 [历史扩展规程](CAPACITY_VERIFICATION.md#独立-linux-集中验收)

## 组件取舍与适用性

| 技术 | 决定 | 替代方案及理由 | 重新评估条件 |
| --- | --- | --- | --- |
| OpenFeign | 替代 | 已运行的 Spring HTTP Service Client 和有界 JDK HTTP 调用承担现有职责 | 同步客户端需统一跨服务策略时 |
| Sentinel | 替代 | 当前 Gateway 断路、超时与降级用 Resilience4j，主体配额用 Bucket4j | 有现有组合无法满足的已测需求 |
| LangChain4j | 替代 | Spring AI 已承担模型接入与 MCP SDK 集成 | 稳定能力或兼容缺口影响真实任务 |
| 自研身份签发服务 | 替代 | Keycloak 签发，知识权威负责应用成员与许可 | 已选身份服务无法覆盖实际授权场景 |
| Ollama / 本机生成 | 替代 | V2 生成统一由 Assistant 的 Spring AI 供应商适配处理。本机验证证据继续归档 | 当前生成方案无法满足已批准业务条件 |
| Nomic Embedding | 替代 | 迁移为百炼目录向量配合词法，使用独立授权及索引配置指纹 | 获准数据对照质量与成本 |
| 本机实验 Rerank | 取消 | 保留已验证的词法路径及历史实验。专业 `qwen3-rerank` 已用构拟候选验证，尚未进入在线运行 | 独立实际评估显示质量收益，且满足延迟、数据用途和费用 |
| Redisson | 条件项 | 当前使用 InnoDB 条件更新和租约维护一致性，Redis 用于读缓存和入口预算 | 证据表明存在数据库不适合承担的分布式协调 |
| Kubernetes | 条件项 | 当前可验入口为 Compose 与两服务 OCI 制品 | 正式目标拓扑和集群验收明确后 |
| Spotless | 未立项 | 当前 Java 工程约束由 ArchUnit、Mapper 检查和差异检查验证 | 项目采用明确 Java 格式化规则时 |
| Kafka / RabbitMQ | 不适用 | 治理事件与任务现由 RocketMQ 承担 | 出现与现有队列职责不同的真实需求 |

## 证据维护

每次新增、升级、替换、移除技术或补齐验证后更新相关行，核对统计和跨文档入口。缺实测的领域留在实际证据所支持的等级。技术选型更新 [TECH_SELECTION.md](TECH_SELECTION.md)，运行记录更新对应验收文件。详细的领域职责、架构技术应用和每批验收分别由 [服务目录](SERVICE_CATALOG.md)、[实现手册](ARCHITECTURE.md#高级架构能力与实现手册) 和 [技术验收](TECH_ACCEPTANCE.md) 承接。

扫描证据包括仓库 POM、Maven 树、前端锁文件、Java 源码、版本化迁移、配置、Compose、运行服务及两个 CI。树日志为 `.runtime/bizatlas-v2/stage2-tech-stack-v1-tree.log` 与 `stage2-tech-stack-v2-tree.log`。相关传递依赖、供应链扫描和暂定版本的出处见 [依赖验证][dependency]。实际裁决以对应运行回执和当前版本为准。

[dependency]: DEPENDENCY_VERIFICATION.md
[foundation]: FOUNDATION_VERIFICATION.md
[runtime]: LOCAL_RUNTIME.md
[contracts]: CONTRACTS.md
[shadow]: SHADOW_VERIFICATION.md
[search]: SEARCH_VERIFICATION.md
[graph]: GRAPH_VERIFICATION.md
[events]: RECONCILIATION_VERIFICATION.md
[resource]: RESOURCE_VERIFICATION.md
[ai]: ASSISTANT_VERIFICATION.md
[obs]: OBSERVABILITY_VERIFICATION.md
[capacity]: CAPACITY_VERIFICATION.md
[v1]: V1_BASELINE.md
[v2-ci]: https://github.com/lirji/BizAtlas/actions/runs/46924151866

### R81 真实模型与检索质量专项

本批复核 Spring AI 2.0.3、OpenAI/DeepSeek 生成、Embedding、SmartCN Elasticsearch、精确 Authority 与前端回放的对应实现及受控证据。新增本地候选排序、答点与来源核对、降级原因和失败计量。现有依赖及正式启用状态沿原记录。53 项技术均保持已有接入级别，已验收 L5 共 14 项。真实账户与语义小样见 [首轮 OpenAI 验证](AI_SPECIALTY.md#首轮-openai-验证)，全库语义收益、独立业务评分与上线条件继续按专项验收。

全库语义续批在现有 Search JAR 和 Elasticsearch 9.4.8 验证结构化切片、失败续传、策略隔离与查询降级。Assistant 在 Spring AI 2.0.3 现有派发链复验缺证和答点，Java 21 `BigDecimal` 承担构拟试算，React 工作台使用类型化金额。Python 本轮使用 3.11 运行专项工具。技术总账为 53 项，L5 为 14 项。真实全库向量、完整生成和正式启用继续按专项验收。 [本批验证](TECH_ACCEPTANCE.md#r81-全库语义与可信答案)

### R81 业务任务与工具编排

在既有 Spring AI、Java、Search 和 Authority 入口加入编号式精确答点、部分证据回退、词法取证和只读工具选择，前端复用当前工作台。GPT-5.4 mini 固定快照只做隔离对照。验证范围等待独立领域签收与正式在线效果，技术资产统计仍为 53 项、L5 为 14 项。 [业务任务与工具实测](AI_SPECIALTY.md#r81-业务任务验收与工具编排)

### AI 会话记忆与上下文

Assistant 采用现有 Spring AI 2.0.3 ChatMemory 构建请求内短期窗口和本地抽取式摘要。MySQL 8.4 与现有 Mapper 维护世代、回合与当前权利；Search 私有词法入口处理衍生查询。前端沿原工作台显示设置与回执。没有新增服务、依赖或供应商，技术总数和 L5 口径沿当前账本。 [阶段与验证](AI_MEMORY.md)

个人记忆仍使用 Assistant MyBatis Mapper 与 MySQL，精确引用按当前权限及修订复核，Gateway 转发已有会话主体。未新增存储组件或提升 L5 数。 [个人记忆](AI_MEMORY.md#个人确认记忆)

实际使用批次复验 Spring Security 7.0.9 的 OIDC 回调与 WebSession CSRF、Spring AI 2.0.3 的用量和工具结束原因、Chromium 上的 Vite 8.4.0 预览，以及 MySQL 8.4.11 的会话、记忆及任务。正式启动器用既有 Compose 独立配置两个本地能力。技术分母 53 项，完整验收保持 14 项 L5。正式与隔离的启用状态及范围见[技术验收](TECH_ACCEPTANCE.md#ai-实际使用与业务答案优化)。

探索批次审核模式复用现有 Spring Security、Authority 策略锁、MyBatis XML、MySQL V009 加法迁移、RocketMQ Outbox 和 Gateway 同源认证。个人审核接收本人签收的 SHA-256 绑定材料，React 管理端承接显式确认。技术统计仍为 53 项、14 项 L5。 [批次审核与发行](CONTRACTS.md#企业与个人批次审核模式)

### R83 搜索与助手实用化候选

本轮沿用 53 项既有技术资产及 14 项 L5 口径。R83 正式仍使用既有镜像和开关。候选在 Search、Assistant、Gateway、Web 及既有 Python 工具内交付精确引用、原生清单装载、权威原句答点和界面交接。无新依赖、数据库迁移或独立服务。正式与候选测试环境和评测样本详见 [搜索验收](SEARCH_VERIFICATION.md#r83-搜索实用化候选) · [助手验收](AI_SPECIALTY.md#r83-搜索交接与本机业务答案)。

### R83 检索和业务答案攻坚候选

Search 复用已装载的 Elasticsearch 9.4.8 全文投影以及项目现有 SmartCN 词法组件。Authority 在现有 MySQL 8.4.11 权威读取中补充规则反例区间，Assistant 沿 Spring AI 2.0.3 现有配置及本机确定性工具核验答点，图谱使用 Neo4j 5.26.34 的实际 R83 拓扑。沿用 53 项技术资产及其中 14 项 L5 的口径。改动范围含 Java、既有 Python 评测和开关示例，依赖、锁文件、表结构和技术分类总数保持原口径。词法候选的隔离质量测量已完成，R83 向量和供应商答案质量待新授权及实测。 [搜索验收](SEARCH_VERIFICATION.md#r83-中文问句和业务答案攻坚) · [准出审阅](MODEL_AUTHORIZATION.md#r83-质量攻坚审阅批次)

### R83 原卷恢复与应用发布

实核 53 项已接入，50 项承担实际业务，L3 / L4 / L5 分别为 3 / 36 / 14。Java 与工程 6、微服务治理 8、数据与缓存 6、消息与任务 2、搜索与图谱 3、AI 与工具 7、身份与资源 3、可观测性 7、前端与部署 4、测试与交付 7。此次调整 Colima 预算和两项容器限额，沿用原依赖、锁文件及迁移。正式使用 MySQL 8.4.11 和原 R83 投影。现役检索与候选实验分别记录。 [原卷恢复](../../../v2/runtime/FORMAL.md#r83-正式恢复与发布窗口) · [正式检索](SEARCH_VERIFICATION.md#r83-正式入口同题复测)

### R83 本机答案适用性

本轮只改 Java 21 Assistant 的原句适用性和本机选句，继续使用现有精确引用、公式工具和授权检查。无依赖、锁文件、存储结构或部署变更。复算明细仍为 53 项，L3、L4、L5 分别 3、36、14 项，50 项承担实际业务，39 项未达到 L5。[定向回归](AI_SPECIALTY.md#r83-数量与处置条件复核)

### R83 题设试算与交接取证

沿用 Java 21、现有词法搜索、权限、React 和 Playwright。未新增依赖、存储或部署变更。重算明细 53 项接入，L3、L4、L5 各 3、36、14 项，50 项承担实际职责，39 项未达到 L5。[复核范围与逐题证据](AI_SPECIALTY.md#r83-题设试算与交接取证)

### R83 排程零容量与题设边界

原有 Java 21 Assistant、词法检索及浏览器回放链路，无依赖、锁文件或部署变更。按明细复算，接入 53 项，L3、L4、L5 分别 3、36、14 项。50 项实接业务或工程职责，39 项待验。[验收明细](AI_SPECIALTY.md#r83-排程零容量与题设边界)

### R83 发布核验与发票余量

沿用 Java 21、单次词法检索、Authority 精读、React 与 Playwright，无依赖、锁文件、表结构或部署变更。按明细复算接入 53 项，L3、L4、L5 各 3、36、14 项。50 项实接业务或工程职责，39 项待验。[验收记录](AI_SPECIALTY.md#r83-发布核验与发票余量)
