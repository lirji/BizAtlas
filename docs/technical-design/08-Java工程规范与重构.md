# Java 工程规范与重构

## 错误编码与恢复语义

V1 和 V2 编译同一份 JDK 错误基础代码。每个业务模块定义稳定 `code()`、默认 `message()` 与失败类别。`BusinessException` 用于已识别的业务拒绝。`ValidationException`、`SystemException` 与 `InfrastructureException` 兼容既有参数、状态和 IO 捕获路径。底层原因随异常保留。程序优先使用所属枚举、明确分类或协议状态判断，模板参数限定在当前受众可见的范围。外部请求中的连接地址、密钥、数据库错误和堆栈不得写入 HTTP 或 SSE 响应。 [共享契约](../../shared/java/bizatlas/contract/error/ErrorCode.java)

V1 继续通过 `ApiError` 与原问题响应资源输出既有字段。细分校验在服务内部有独立标识，HTTP 保持 `INVALID_ARGUMENT`。V2 审核、发行、撤回和送审复用发布分类到空响应体的 HTTP 映射。生产、规划和助手保持各自的 ProblemDetail 与流式协议。Gateway 与助手共享已发布的助手降级编码。相同语义的 V1/V2 修订冲突沿用已有兼容编码。 [HTTP 契约](../delivery/bizatlas-v2/CONTRACTS.md) · [V1 兼容测试](../../backend/src/test/java/bizatlas/common/WireCompatibilityTest.java)

| 业务归属 | 错误定义位置 |
| --- | --- |
| V1 公用与认证 | `common.ApiError.Code`、`identity.AuthErrorCode` |
| V1 知识、编辑、规划、公式和助手 | `knowledge.KnowledgeErrorCode`、`publication.PublicationErrorCode`、`planning.PlanningErrorCode`、`formula.FormulaExpression`、`assistant.AssistantErrorCode` 及 `AssistantModel.Issue` |
| V2 网关与目录 | `gateway.GatewayErrorCode`、`catalog.CacheErrorCode` |
| V2 知识权威 | `authority.domain.KnowledgeErrorCode`、`authority.domain.PublicationErrorCode`、`authority.GovernanceRelayErrorCode` |
| V2 搜索、图谱与资源 | `search.SearchErrorCode`、`search.SearchProjectionErrorCode`、`graph.GraphErrorCode`、`resources.ResourceErrorCode` |
| V2 消息与对账 | `contracts.MessageErrorCode`、`reconciliation.TaskErrorCode` |
| V2 规划与生产 | `planning.PlanningErrorCode`、`planning.application.ProjectWrites.Reason`、`production.ProductionErrorCode`、`production.application.DraftSaves.Reason` |
| V2 助手与模型 | `assistant.AssistantErrorCode`、`assistant.ModelErrorCode`、共享 `AssistantHttpErrorCode` |

提交前从项目根目录运行 `java scripts/JavaErrorGovernance.java .`。V1 CI 扫描 V1、V2 和共享生产源码，并拒绝新增未审定的字面异常、响应错误码和重复编码。工具使用 JDK AST。已有公开兼容别名在门禁中具名登记。种子安装、JDK 算法、CLI 用法及内部资源读取各有精确例外。运行依赖的日志与追踪用现有 Trace ID 串联。测试文件以及框架内部的无固定提示异常可保留标准类型。 [源码检查](../../scripts/JavaErrorGovernance.java) · [诊断例外](../../scripts/java-error-diagnostics.tsv)

同一 AST 规则在 `cd76af7` 的 207 个生产 Java 文件扫描出 244 个字面异常或响应编码位置。整改后的 235 个文件覆盖 V1、V2 十个制品、V2 事件契约和共享错误契约。剩 30 个有理由的技术诊断位置，净减少 214 处。已登记 310 个错误定义，门禁中未登记的位置与编码冲突均为零。V1 恢复 R81 的 MySQL 副本执行 17 项测试，V2 十制品、10 项代码测试及 1 项真实 MySQL 测试通过。通用质量门禁有格式化工具缺失限制。运行证据见 `.runtime/bizatlas-v2/l5-specialty-error-baseline.tsv`、`l5-specialty-v1-mysql-restored-retry.log`、`l5-specialty-v2-verify.log`、`l5-specialty-v2-final-2.log` 和 `l5-specialty-hygiene-final.json`。

消息恢复按异常发生点验证。Schema 及格式失败仍进入原识别分支。权威 503、IO 失败和消费事务失败继续向上游传播，投影完成后才允许确认 Broker 位点。事务类型和幂等键沿各自用例维持。 [消息和事务验证](../delivery/bizatlas-v2/RECONCILIATION_VERIFICATION.md)

## 基线与范围

R75 的正式分支基线为 `cc38383`，运行依旧采用单个 Java 21 / Spring Boot 4.1.3 应用、MyBatis-Plus XML、MySQL 8.4 和同源网页。重构前有 41 个 Java 源文件同处 `bizatlas`。已有 Java/MySQL、23 项 HTTP 契约、浏览器、历史发行与 MCP 验收。固定 [基线流水线](https://github.com/lirji/BizAtlas/actions/runs/46777791721) 和 [发行回执](../delivery/bizatlas-v1/industry-acceptance-r75.json)。

研发范围包括 HTTP 边界、身份与访问事务、知识和发行、目录及质量、生产与治理、规划、AI、Mapper 与配置。保持既有 HTTP、JSON Schema、数据库及全部历史发行语义。兼容性专项复查会话、草稿、任务、规划、下载、MCP、授权和撤回。日常数据以现有 R75 发行与备份为准。

## 首轮发现

| 优先级 | 实际问题和现场 | 调整方向 |
| --- | --- | --- |
| P1 | 生产源码共处一个包。规划、AI、审核通过包可见性读内部 Mapper、记录和状态。MyBatis XML 的 namespace 依赖 Java 类名。 | 按真实职责迁移，逐一收缩公开读写能力。随批核对 Spring 扫描与 XML 绑定。 |
| P1 | `SeedData` 的 JSON 读取、结果组装、查词正则和摘要被在线读取、模型、编辑器与规划静态引用。助手还依赖 `DraftEditor` 检查请求标识。 | 把确定通用的协议取值与摘要移到公用边界。业务参数与提示留在所属职责内。 |
| P1 | `ApiError` 已提供统一 Problem 负载。安全过滤器、模型流和编辑路径仍有内联 code 或显示文案。 | 复用同一个异常及负载契约，给固定 code 与消息明确归属，先覆盖通用和鉴权路径。 |
| P1 | `AssistantModel` 有 8 个分散的 `@Value` 参数，`SeedData` 与 `PolicyFence` 分别读取同组发行选项。 | 类型化读取既有配置键、环境变量及缺省值，保留模型降级、并发限额和发行事务保护。 |
| P2 | `DraftEditor`、`BusinessAssistant` 与 `SystemPack.Section` 分别维护同一部分知识类型编码。知识版本、发行 head 与用途也存在固定字符串比较。 | 将有共享业务语义的固定集合归属知识契约，显式稳定编码。旧数据和协议值沿 API 边界映射。 |
| P2 | 运行维护 `taxonomy_version`、`taxonomy_term`、`term_alias` 与精确分面；当前缺少独立、需要运营动态维护的普通字典用例。 | 保留版本化分类与词表。按词表、固定枚举、普通选项和运行配置规则决定后续扩展。 |

## 批次与验收

| 批次 | 实施范围 | 保护与回退 |
| --- | --- | --- |
| J01 | 固定语义、公用结构取值、Problem 负载、配置/登录边界 | 以 R75 为基线核对 JSON、公开错误码、回执摘要和 Spring 绑定；可逐提交回退。 |
| J02 | 迁移规划、助手、作者工作区等可分离用例；梳理知识读取、发行及安全之间的业务入口 | 编译、Mapper XML 绑定、真实数据库及受控模型调用；每批更新依赖证据。 |
| J03 | 复杂规则清理、规范与可执行模块依赖检查 | 固定历史发行和权限快照，执行全套业务回归，明确保留事项。 |

## 当前验证

- R75 CI 已通过静态知识、历史、OpenAPI、Java/MySQL、构建及浏览器。迁移前从实际运行、源码、Mapper XML 和现行契约建立基线。

### J01 已验证

`common` 接管 JSON 字段、结果行、SHA-256 和 HTTP Problem。归一化由目录负责，种子类移除被在线服务调用的工具方法。公共和鉴权错误改从项目消息资源读取，保留历史 code、HTTP 状态及提示。AI 与种子通过类型配置绑定原环境变量；配置打印排除凭据。验收 R75 启动重验所有已安装回执，七项单元测试及 23 项真实 HTTP 操作通过。接续 J02 的身份、规划、助手及编辑边界。

### J02 身份边界已验证

`identity` 拥有账户凭据、空间授予与 policy clock。将原数据库查询逐条移到专属 Mapper XML，Java 调用其他用例时只返回账号号和自然人键。会话、过滤器、OpenAPI 路由分文件，锁、事务传播和角色结果沿用 R75。正常启动使用清理构建，避免包移动后将旧类带进制品。编译、七项单测、验收 R75 旧回执复用和 23 项 HTTP 操作通过。

### J02 规划已验证

`planning` 独立拥有项目 Mapper、用例、端点和推荐规则。系统别名归目录语义，规划通过固定发行的可读视图取得端点及授权知识。选型决定显式按原编码序列化。验收 R75 中实际创建和导出 R74、R75 两个项目及精确验收引用通过。

### J02 助手、读写分离与生产已验证

助手独立维护检索编排、模型适配、事件流和历史 XML。通过固定发行视图读取已发行正文与资源，生产任务通过助手历史服务读取授权的缺口引用。历史重新核对当前发行、政策栅栏和来源许可。已发行资产查询与审核写入 XML 分开。

知识读取独立拥有目录、关系、知识投影、研究包和质量矩阵。作者工作区、导入、审核、发行及种子安装共用生产模块，通过类型化发行头和目录 API 读取指定发行。保留安装与审核对同一不可变清单的事务编排。R75 新旧服务的 13 道助手题按顺序逐项比较，状态和精确引用一致，命中数均为 12，未命中的是商业知识题。知识读取分包后，HTTP 契约和 133 个递归知识包通过运行验证。

## 研发目录与依赖

原工程的 41 个 Java 源文件均在 `bizatlas`。现在根包保留启动类，业务类按职责组织。HTTP 接入按 `*Api` 定位，用例负责事务和授权，Mapper 接口包内可见并匹配 XML。简单模块维持平铺，按实际复杂度分出解析和投影。

| 包 | 职责 | 依赖方向 |
| --- | --- | --- |
| `identity` | 登录、会话、授权、账户标识、读写政策栅栏 | `common`、`configuration` |
| `catalog` | 业务词汇、检索文本归一及分面标签缺省 | 包内规则 |
| `knowledge` | 发行读取、历史、关系、条件、继承、目录、检索、质量矩阵及研究包 | `identity`、`catalog`、`common` |
| `publication` | 草稿和图片、任务、导入与恢复、审核、撤回、发行和种子 | `identity`、`catalog`、`knowledge`、`assistant`、`configuration`、`common`、`draft` |
| `draft` | 在 V1 和 V2 共用的草稿正文结构与校验 | JDK |
| `assistant` | 已授权证据检索、模型与流式适配、导出前校验、历史 | `identity`、`catalog`、`knowledge`、`common`、`formula` |
| `formula` | 在 V1 和 V2 共用的十进制算式解析与执行 | JDK |
| `planning` | 规划建议、选型、项目快照、精确导出 | `identity`、`catalog`、`knowledge`、`common`、`projectcontext` |
| `projectcontext` | 在 V1 和 V2 共用的项目上下文、选型决定与输入校验 | JDK、Jackson 注解 |
| `common`、`configuration`、`contract` | 公共协议工具、跨模块配置绑定、既有 OpenAPI 端点 | 各包内部与框架 |

## Java 开发规范

- 类型、生命周期、关系、证据、用途、发行通道、审核动作、模型状态、任务及选型按职责维护枚举。显式稳定编码用于 API 和存储，显示文案独立维护。用户输入在边界解析，旧发行的索引及投影保留已冻结的编码和顺序。
- 有共享语义的协议值使用归属模块常量。界面不能动态修改的容量上限、结构规则和超时预算由拥有者命名。部署可调参数采用 `@ConfigurationProperties` 和原环境变量。凭据禁止输出。分类、词表、术语和别名继续由发行精确绑定版本。以管理者有实际独立维护需求且无需随发行冻结为增加普通字典的前提。
- 错误由 `ApiError` 组装统一的 HTTP 状态、公开代码、提示和 traceId。通用、鉴权和冲突消息使用公共消息资源，作者工作区的校验与模型失败提示由 `PublicationProblems` 和模块资源管理。动态校验说明留在相应业务边界。日志使用 SLF4J 安全字段。AI 主模板随制品打包于 `prompts/assistant`，文件名带版本，修改时按独立评估验收。
- HTTP DTO、用例内部值和 Mapper 行各自承担入参、规则和数据映射。有字段披露约束的结果由投影构造，保留现有 JSON 字段与排序。多表投影可在认可边界内沿用显式列名的 `Map`，精确发行头、账号标识、规划状态使用小 record 或枚举。公共方法和关键分支以中文说明依赖和约束。
- SQL 放在归属模块 Mapper XML，使用命名参数和绑定值。只有明确获授权的选集进入批量查询。对查询检查作用域、排序、上限、索引或必要执行计划。读写事务继续集中在政策栅栏和业务用例，调用者复用授权与修订检查。模型 I/O 在数据库事务之外，请求断开和超时先释放模型侧资源，披露前重查。
- Java 导入依次为 JDK、外部框架、项目、静态导入。用 `ModuleBoundaryTest` 检查实际编译依赖、禁止跨模块 Mapper、校验 Mapper XML 归属，随 `mvn -f backend/pom.xml test` 执行。HTTP 行为变化以当前 OpenAPI、真实 MySQL 和浏览器回归验证。对历史兼容的改动补固定发行测试，必要时比较导出原始字节。

### 源码注释

| 层级 | 应记录的内容 |
| --- | --- |
| 核心类 | 使用中文 JavaDoc 说明业务领域、主要职责、数据归属、依赖与适用边界。涉及并发、权限或一致性时写明依赖的机制。 |
| 关键方法 | 说明前置条件、特殊返回、业务拒绝、事务边界、外部副作用与重试语义。用 `@param`、`@return`、`@throws` 和 `@see` 记需要额外理解的契约。 |
| 重要字段、常量和枚举 | 记录稳定编码、单位、默认及上限、命名空间、版本、统计口径与兼容要求。参数或字段的直观语义由命名表达。 |
| 复杂业务分支 | 说明流程合法性、精确引用、历史、撤回、并发冲突、幂等、补偿以及失效结果如何处置。 |
| 技术机制 | 对缓存、事件与位点、检索与图谱、模型与调度及链路观测说明关键取舍、上游条件和实际失败语义。 |

Controller 注释关注调用权限、协议和返回限制。应用服务与领域对象解释业务不变量、事务与状态转换。Mapper 说明有效数据范围、锁、条件更新和结果口径。消费者、任务和配置记录事件身份、预算、回放或降级及默认值。DTO、VO 和工具留出必要的业务语义，采用中等偏详细的中文表达。简单方法和清楚的字段由代码本身表达。

新增或修改 Java 时，核对相邻注释与实际 Java、SQL、配置和契约。删除已经失效或者只复述实现的说明。纯注释专项应比较 Java 源码的程序结构并执行对应回归。发现行为缺陷时另开业务改动，记录观察证据。

### 注释专项复验

本批扫描 V1、V2 十个制品模块、V2 消息契约和共享错误契约的 255 个 Java 文件，其中生产文件 243 个。调整 37 个文件。增加类 JavaDoc 1 处、方法 JavaDoc 19 处、变量及常量 JavaDoc 8 处。修订原有类 JavaDoc 5 处、方法 JavaDoc 4 处，另补充关键分支内说明。按 JDK 语法树比较全部 255 个文件的声明和可执行程序，差异为零。

| 典型位置 | 调整前 | 本批说明 |
| --- | --- | --- |
| `CatalogLookupCache.find` | 简述同键冷读与短期缓存 | 说明固定发行、Caffeine 实例内合并、内部空结果及未装载发行的差异，补四个统计计数口径。 |
| `PolicyFence.protect` | 只说明最终共享锁 | 记录重复读与当前读的顺序、回调可重跑次数、并发修订后的弃用和失败语义。 |
| `GovernanceBatchConsumer.run` | 只说明异常保留位点 | 说明物理队列的独立水位、回执顺序，以及已提交业务效果在重放时的幂等要求。 |
| 搜索、图谱与助手 | 多处只注明工具或读取用途 | 记录候选和权威授权的边界、迟到事件不得回退当前拓扑，以及模型返回前复验完整权威证据。 |

V1 Maven 执行 16 项单元及契约测试，默认跳过需指定隔离数据库的测试。V2 Maven 执行 18 项，通过十个制品构建，包含真实 MySQL 对账用例。Java 错误门禁的未归类位置与过期例外均为 0。通用门禁通过，仓库未配置独立格式化或静态分析工具。证据保存在此任务工作树的 `.runtime/java-comment-readability/`。

## J03 规则、查询与兼容

研究包将登记成员解析交给共享的 `ResearchPackRegistry`，使质量矩阵与导出依据同一套版本、递归边界及依赖检查。包下载先完成授权、来源和选集闭合，再批量查声明和证据。该段查询由每张卡两条降为一个选集两条。对 26 张卡的 R74 和 R75 方案，该段由 52 条降为 2 条。保留发行信息、声明顺序、证据顺序及来源过滤。知识详情仍只读当前卡片，预览不取正文所需的声明和证据。

精确版本、上架和撤回沿用原数据库、可见性事务、快照与回执。协议、数据定义和运行依赖同基线。模型入口及原主模板内容相同，模板仅调整打包位置。现有词表标签优先于代码中的分面缺省名称。

共享工具检查仍会提示人工复核事务和已命名边界值。事务复核确认读侧仍采用带重复读和最终 epoch 核对的独立事务，写侧持锁提交并按披露范围更新 epoch，安装、审核、撤回及草稿提交继续单事务办理。研究包两条批量 SQL 与其余读取在同一权限快照内。模型请求与领取、保存分开，完成后重查快照，未引入新的执行器、缓存或远程依赖。

## 实测记录

| 验证 | 实际结果 |
| --- | --- |
| Java 与 MySQL | 从隔离 R73 快照恢复并安装 R74、R75，10 项 Maven 测试通过。最终制品从独立 R75 快照再跑 10 项，涵盖真实授权、并发撤回、审核、导入恢复、草稿、任务、项目、助手历史及静态模块依赖。 |
| 交换与历史 | R1–R75 冻结输入一致，Schema 与 OpenAPI 检查通过。实际服务通过 23 项 HTTP 操作，并重验固定历史版本、过滤、CSRF、分页、权威用例与 133 个递归知识包。 |
| 浏览器 | 完整生产构建运行 72 项通过，开发专用设计系统用例按条件跳过。最终制品复验助手检索、只读边界、研究包、批次恢复和行业入口 5 项。 |
| 导出与 MCP | R74 和 R75 的预览、JSON、Markdown 共 6 份逐字节一致。MCP 8 项工具调用通过，读者账户的导出被拒绝。 |
| 助手真实运行 | R73 固定新留存语料保持 2/8 命中。回环 Ollama `qwen3:8b` 完成探活与实际生成，漏斗题引用可回查到指定发行。首次汽车题模型响应不合规则，按既有校验降级到检索。 |
| 日常入口 | 本机 15173 使用重构后的应用，仍读取 `bizatlas_daily` 的 R75，种子回执为 `be108cb322a7245e`。重启前备份校验通过，17 张业务及发行表的行数和内容摘要一致。浏览器登录会话按原有应用重启机制重新建立。 |
| 实施检查 | `git diff --check`、编译、类型、统一 Problem 与异常检查通过。通用门禁报告为带限制完成，人工复核事务和已具名边界。仓库无统一格式化工具或独立静态分析配置。 |

本机详细证据位于 `.runtime/java-refactoring/`，基线及最终固定知识包位于 `packs-original`、`packs-exact`。CI 从同一构建入口重跑静态、Java、MySQL 与浏览器。 [BizAtlas CI](https://github.com/lirji/BizAtlas/actions/workflows/bizatlas-ci.yml)

## 保留事项

继续使用单部署应用、MyBatis-Plus XML 和既有 MySQL 数据库。词表和分面按发行管理，按实际用例演进普通字典。已确认的作者、发布、关系和投影边界可以支持以后更窄的持久化 DTO，但联表投影及种子原始字段当前沿用 Map 并通过回执核对。搜索分面和导出其余步骤保留原查询形态，只有研究包声明与证据的批量收益在本次实现。正式领域核验和真实试点仍沿原建设路线。模型联网与业务答案完整率继续在 AI 质量专项评估。

## R75 后工程质量复验

在 Java 21 对 `cc38383` 的生产源码和本轮收尾源码使用同一 [JDK AST 统计](../../scripts/JavaQuality.java)。模块按编译产物的项目内依赖复核，扫描到 19 条跨包边，零循环。以前 41 个文件同处根包。实测发现助手会话、草稿图片及审核图片输出仍直接或间接使用 Mapper 行。本轮改用助手会话和作者工作区的用例投影，保留既有字段、图片去重摘要输入和 SQL 映射。

| 指标 | 重构前 | 本轮 Java 收尾 |
| --- | ---: | ---: |
| 文件、物理行、带方法体的方法 | 41 / 5,932 / 403 | 63 / 6,709 / 501 |
| 最长类文件 | `ExploreRead` 497 行 | `ExploreRead` 507 行 |
| 最长方法 | `SeedData.create` 162 行 | `SeedData.create` 162 行 |
| 最高估算复杂度 | `BusinessAssistant.select` 45 | `BusinessAssistant.select` 45 |
| 研究包主编排 | `SystemPack.build` 110 行、41 | `SystemPack.build` 110 行、41 |
| 8 行以上完全相同 AST 方法体 | 0 组 | 0 组 |
| 直接传入 `ApiError.invalid` 的字符串字面量 | 80 处 | 28 处 |

根包 1 个文件，`knowledge` 19，`publication` 16，`assistant` 9，`common` 5，`identity` 和 `planning` 各 4，`catalog` 3，`configuration` 和 `contract` 各 1。物理行包括空行、注释和声明。方法复杂度按条件、循环、短路运算、分支和异常捕获估算。重复检查只识别整个方法体的标准化 AST 完全相同。人工对照后，目录、读取和研究包还分别构造选集，按各自视图与权限控制复用。继续关注种子安装、研究包编排和助手取证的密度，按实际再改的用例拆分。

现有固定编码、兼容映射、统一 Problem、模块参数化消息、版本化词表、`AiProperties` / `SeedProperties` 和独立 Prompt 均在源码中确认。28 处直接提示集中在入口参数及查询校验等路径，遇到复用或可变字段时继续迁移。当前动态分类由版本化词表提供，无新增普通字典需求。复查事务和批量查询时，研究包声明与证据原为按成员读取。26 张卡的实测范围沿用该段由 52 次到 2 次的查询形状，R74/R75 的预览、JSON 和 Markdown 已逐字节对照。资产与历史回复等其他读取按各自用例验证。

本次对 R75 教育培训包的一个 JSON 请求用 MySQL `performance_schema` 查询增量复核。声明投影及其证据查询各一次，另有一次独立的来源许可查询。原方案的 52 次来自按 26 张卡逐张读取两类记录的实现。运行记录见 `.runtime/post-r75-quality/java-pack-sql.json`。

随 Maven 执行的边界测试校验同包 Controller 禁止依赖 Mapper 及嵌套行，Mapper 方法也禁止内联 SQL 和 Provider 注解。CI 输出 AST 统计。阈值指标用于定位评审对象。隔离 MySQL 8.4 从 R75 验收快照恢复后，10 项 Maven 用例全部通过。JaCoCo 8.13 在该次 JVM 实测生产代码行覆盖 1,922/3,568（53.9%），分支覆盖 952/2,517（37.8%）。覆盖包括模型协议、兼容和 MySQL 集成。作者工作区行覆盖 18.3%、分支 9.2%，需结合浏览器草稿、图片、审阅与撤回链路判断。

## Java 代码质量验收清单

沿现有模块和契约审查改动。自动判定覆盖可精确识别的语法和编码约束，其余按真实调用、运行或数据证据复核。

| 项目 | 验收依据 |
| --- | --- |
| 中文源码注释 | 核心类和方法的职责、重要参数和关键分支的业务原因与实现、契约、SQL 和配置一致。 |
| 业务异常 | 所属稳定错误码、受众提示、原 cause 和 HTTP/事件语义。两套 CI 执行 `JavaErrorGovernance` |
| 状态、类型、业务常量 | 核对 API、数据库与历史快照的显式编码。共享值由所属模块维护 |
| MQ 主题、Tag 和消费组 | `GovernanceChannel` 与 `EventSchema`。Java 门禁拒绝在其他 V2 生产类重新填写治理通道常量 |
| 缓存 Key、TTL、容量 | `CatalogLookupCache`、`CatalogCacheSettings`，验证发行维度、键空间、容量和权限校验 |
| ES、Neo4j 访问 | 查索引归属、查询预算、参数化 Cypher、投影回执、幂等和故障重试 |
| 可调配置、线程池、限流与熔断 | 核对类型绑定、原默认、超时、隔离范围及降级验证 |
| 动态业务字典和任务编码 | 核对现有发行词表、任务定义和版本来源。检查导入与调度重复操作 |
| Prompt 与模型配置 | 查看版本化资源、模型参数配置、脱敏、超时、降级及评估输出 |
| DTO、VO、Command、Query 和 Entity | 检查 HTTP、用例、仓储职责和必要转换。复用边界已明确的工具 |
| Controller 与领域依赖 | 检查应用入口、数据所有权、依赖方向和事务边界。保留 Maven 构建及 ArchUnit 证据 |
| SQL 及复杂持久化操作 | 检查 Mapper XML、绑定参数、权限条件、重试和并行副作用 |
| 日志、Trace ID 及注释 | 核对透传、脱敏、故障原因及关键依赖，运行链路用 Trace ID 回查 |
| 工程质量及维护风险 | 查复杂度与重复逻辑检查结果，结合真实业务路径和测试决定是否重构 |
