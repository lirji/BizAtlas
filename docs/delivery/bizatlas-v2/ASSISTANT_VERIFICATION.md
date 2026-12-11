# V2 本机 AI 接入与参考目录验证

当前运行见 [DeepSeek 统一运行与候选草稿](#deepseek-统一运行与候选草稿)。保留的本机模型、实验重排及离线向量证据为历史验收。

Spring AI 2.0.3 支持当前 Boot 4.0.10。LangChain4j 也提供 Boot 4 starter、模型接口和结构化输出。BizAtlas 采用 Spring AI 作为 V2 主框架，复用现有 Spring 依赖、运行治理和模型用量接口。已有 V1.x 业务助手继续提供原有使用入口。 [Spring AI 2.0.3](https://spring.io/blog/2026/11/20/spring-ai-2-1-0-GA-available-now/) · [LangChain4j Spring Boot](https://docs.langchain4j.dev/tutorials/spring-boot-integration/)

首批制品先持调用者令牌读取真实 R81 模块，再把模块标题、摘要和问题提交给回环 Ollama。令牌只用于目录。固定提示 `reference-intent-v1` 返回三个枚举值之一，模型无法提供回执中的目录来源或业务事实。两种模型均为已安装版本，配置拒绝远程地址及其他模型。实际回执记录模型摘要、Prompt 版本和输入输出 Token。 [Ollama Chat](https://docs.spring.io/spring-ai/reference/api/chat/ollama-chat.html)

| 模型 | 实测范围 | 实际用量 |
| --- | --- | --- |
| Qwen3 8B | PLM 工程变更审批页面设计，返回 `DESIGN_REFERENCE` | 输入 263，输出 9 |
| Llama 3.1 | PLM 工程变更概念解释，返回 `KNOWLEDGE_LOOKUP` | 输入 271，输出 11 |

两次回执逐字段匹配同一 R81 来源摘要和原模块。错误 scope 返回 403，未知模块返回 404，本机模型离线时命令失败。证据为 `.runtime/bizatlas-v2/assistant-r81-final.log` 与 `assistant-r81-receipt.json`。业务答案、历史会话、问题自动定位图谱起止点、流式、MCP、规则覆盖及固定八题与盲测继续验收。

## 图谱取证与生成后复查

Qwen3 8B 使用 R81 在线图谱返回的两个业务关系和三个精确版本，判断 PLM 工程变更与 BOM 工艺路线依赖的学习意图。模型输入 438 Token，输出 11 Token。回执中的关系方向、条件与证据摘要来自经过权威检查的路径。

在实际模型完成后、CLI 返回前，于独立 MySQL 副本撤回第一条关系。CLI 二次取证时收到空路径，停止返回先前回执，无关路径继续可读。验收范围为指定起止点的图谱取证、真实模型分类和生成后复查。运行证据为 `.runtime/bizatlas-v2/grounded-graph-r81.log` 与 `grounded-graph-r81-receipt.json`。 [在线读取](GRAPH_VERIFICATION.md#在线读取)

## 确定性计算

V2 从实际 MySQL 权威读取 R81 已有六组定义，共 15 个公式。V1 和 V2 共用原有十进制表达式运算，保留加减乘除、百分比、精度与计算展示。V1 原有自然语言解读及三项公式测试通过。V2 使用结构化业务字段，逐项与独立 Python Decimal 结果比较，覆盖质量放行、APS、ITSM、闭环漏斗、EAM 和 AI 估算成本。 [R81 定义](../../../knowledge-data/product-design/calculations-seed-81.json)

实测拒绝重复 JSON 字段和缺 scope，明确报告缺值、零分母、超范围及备件数量冲突。R80 没有对应 EAM 规格时返回 404。结果同时携带仍需核对的业务条件，数值回执保留精确知识引用。证据为 `.runtime/bizatlas-v2/formula-v1-regression.log`、`formula-r81-final.log` 及 `formula-r81-receipt.json`。

从真实 R81 及治理写入的在线发行 `1000000000` 各自回读 APS 公式，两次 HTTP 响应均为 62.5%，分别保留请求发行号。助手允许与 MySQL 一致的无符号发行及版本范围。超界和含前导零返回 400，未登记的最大合法编号返回 404。演练模型入口关闭。证据为 `.runtime/bizatlas-v2/online-formula-r81.log` 及同名 `-receipt.json`。

## MCP 只读工具

Spring AI MCP 在标准流实际完成 2025-11-25 协商、工具枚举及调用。两项工具明确声明只读，进程以调用者令牌复用同一图谱与计算入口。R81 实际返回 PLM 到 BOM 工艺路线的两跳及 APS 负荷率 62.5%。未绑定主体调用两工具均拒绝，关系撤回后原会话重查路径失败，计算工具仍返回同一精确结果。应用不将令牌放入工具参数。

回执为 `.runtime/bizatlas-v2/mcp-v2-r81-final.log`、`mcp-v2-r81-receipt.json` 与 `mcp-v2-osv-final.json`。 [Spring AI MCP STDIO](https://docs.spring.io/spring-ai/reference/api/mcp/mcp-stdio-sse-server-boot-starter-docs.html)

本批用实际 STDIO 客户端验证 V1 原有八个工具全部注册，另保留 V2 图谱与公式。R9、R81 目录、地图两页、`ux.shop.list@2` 正文及关系、门店调拨注册包的预览和 JSON、真实 Neo4j 两跳与 APS 负荷率 62.5% 已实测。跨调用者、跨专题或发行的分页参数拒绝复用，普通读者拒绝研究包导出，撤回和身份停用立即约束披露。回执为 `.runtime/bizatlas-v2/business-closure/mcp-knowledge-stdio-replay.log`。

`search_knowledge` 在隔离 Elasticsearch、Authority MySQL 和 STDIO 上实测 R81 全文「订单」返回 671 条可读结果，电商专题返回 184 条，重放第二页结果一致，R80 可按精确发行查询。查询、主体、专题、发行、授权或结果顺序变化时拒绝旧游标。撤回后专题结果为 183 条，原游标失效。Search 重启后重新查询可恢复。既有相关性查询接口继续通过。日志 `.runtime/bizatlas-v2/business-closure/mcp-search/replay-final.log`，回执 `mcp-search/a9286650/receipt.json`。在线增量大版本与搜索质量沿各自门禁验收。

以日常 V1 R81 和隔离 V2 STDIO 对照八个系统模块的手册正文与精确链接，三个后台共享页面的 MENU／METRIC 不适用说明，以及四个精确知识的一跳关系、适用条件和判断状态。撤回 `ux.plm.engineering-change.release@1` 后隐藏使用该引用的整个手册章节，其余章节仍可读。日志 `.runtime/bizatlas-v2/business-closure/mcp-parity/replay.log`，同目录 `d8d7aef2/receipt.json`。

同一 STDIO 进程的全部工具现在使用 `BIZATLAS_V2_MCP_BEARER`。旧的图谱、公式变量只在专用值缺省且能确定唯一凭据时作为兼容输入。读取服务继续分别验签和授权。STDIO 把工具、成败和已经验真的主体摘要写至 stderr，stdout 保持 MCP 协议，拒绝时使用未验真标识。图谱和公式的独立命令继续使用各自的凭据。

`smoke-mcp-identity.py` 在实际 MCP 制品上通过 2025-11-25 协商和十项只读工具注册。受控 HTTP 回执验证十个请求携带同一凭据、成功与拒绝日志覆盖、拒绝后恢复，以及旧凭据冲突拒绝启动。实际隔离 Authority 和 R81 MySQL 另使用签名 JWK，已绑定身份成功，未绑定身份被拒，审计字段和 stdout 协议均匹配。依据既有八项知识工具、实际图谱与公式及本批新增凭据与审计回执，MCP SDK 的 STDIO 业务范围达到 L5。证据位于 `.runtime/bizatlas-v2/acceptance-closure/` 下 `mcp-identity.json` 和 `mcp-verified-identity.json`。

新增 `get_design_artifacts` 按精确探索发行与系统读取 `UX_PATTERN`、`FUNCTION` 或 `MENU`，支持页面和功能查询及游标，菜单保留角色、终端和精确引用。新增 `get_project_revision` 按本人项目、修订号和发行读取 Planning 的当前可读结果。两项工具保留 STDIO 既有工具、原主体和交付前的策略复验。制品回归验证十二项只读工具、二十一次同主体 HTTP 请求，以及跨发行规划、授权变化和类型错误的拒绝。另用隔离 MySQL 8.4 执行权威查询核对六种过滤结果，覆盖系统、类型、撤回、精确版本及分页计数。回执见 `.runtime/bizatlas-v2/ai-business-tools/`。这批使用受控上游，真实 Codex 项目任务仍待验。

`recommend_business_systems` 将目标、背景、行业、模式、终端及角色交给本机 Planning 的确定性规则，固定参考空间及用户指定的探索发行。回执含选型建议、精确依据及条件依赖。`get_project_design_evidence` 要求指定所属空间、项目、修订和发行，复用 Planning 的当前所有权与知识证据复验。`get_project_revision` 固定参考空间；个人和团队读取使用返回实际空间的设计证据工具。实际 STDIO 制品通过十四项只读工具与二十八次同主体 HTTP 请求的受控回归，覆盖错版推荐、错空间项目证据及请求正文。回执 `.runtime/bizatlas-v2/ai-business-tools/mcp-planning.json`。

## 图谱业务解释与 HTTP

通过 `explain-graph` 或本机助手 HTTP 入口，对已授权的精确路径生成结构化解释。Qwen3 8B 收到问题、各步主题和关系方向，通过模型端 JSON Schema 选择解释侧重。应用逐条输出实际关系版本、端点、依据及条件。有效证据未登记条件时，回执说明需进一步核实。 [Ollama 原生结构化输出](https://docs.spring.io/spring-ai/reference/api/chat/ollama-chat.html#structured-outputs)

真实 R81 两跳按关系、条件和无关问题各取一例，返回关系解释、条件核对和无关拒答。两条证据的端点、方向、理由和条件与 API 命中一致。运行保留各次实际用量，样本用于验收指定图谱的解释契约。

来自实际发布消息的在线发行 `1000000000` 经网关和 Qwen3 返回同一业务路径的两条精确关系。模型输入和输出用量随回执保存。HTTP、CLI 和 MCP 共享无符号精确发行校验。运行证据为 `.runtime/bizatlas-v2/graph-publication-r81.log` 及同名 `-receipt.json`。 [发行拓扑](GRAPH_VERIFICATION.md#发行拓扑)

HTTP 使用已验签的实际调用者令牌，验证两级 scope 与图谱权威。错误发行返回 404，缺权限与未绑定主体被拒绝。在模型完成后、HTTP 输出前用独立 MySQL 事务撤回关系，返回 409 和 `ASSISTANT_SOURCE_CHANGED`。无关路径仍可读。原图谱分类与 MCP 协议及实际工具读取复验成功。

运行记录为 `.runtime/bizatlas-v2/assistant-http-r81.log` 与 `assistant-http-r81-receipt.json`。问题自动检索、多轮历史、流式答案、业务全量评测及成本汇总继续实施。 [HTTP 契约](CONTRACTS.md#助手图谱解释)

## 网关确定性计算

真实七服务经 Nacos 和 Gateway 运行。关闭 Ollama 演练代理后，助手使用调用者的 JWT 查询 MySQL 权威的 R81 公式。已知产能 120、计划负荷 75 得到 APS 排程负荷率 62.5%，含精确知识引用、算式和待确认条件。从图谱解释到计算结束，模型调用计数仍为一次。

用实际网关走查未签名、缺 scope 和未绑定主体的拒绝，核对非法历史发行、缺值、除零、超范围、重复键、额外 JSON 及超长正文。计算成功响应禁止缓存。证据为 `.runtime/bizatlas-v2/gateway-nacos-reference-r81.log` 及同名 `-receipt.json`。 [HTTP 契约](CONTRACTS.md#助手确定性计算)

## 自动全文取证与进度流

通过真实网关向 R81 查询 EAM 备件库存，分别向在线发行 `1000000000` 查询 APS 排程负荷和本次实际发布卡。Elasticsearch 召回后，由 MySQL 权威核对可见性与精确版次。Qwen3 只选择证据编号，实际返回的标题和摘录由权威提供。三项分别使用 1,032、929、504 输入 Token。零命中直接返回证据不足，未调用模型。 [契约](CONTRACTS.md#助手自动全文取证)

实际 SSE 客户端在模型完成后仍被演练代理暂时扣留时已读到检索和筛选进度。释放模型响应后收到复查进度和经核对的最终证据。分别在普通 HTTP 和 SSE 请求中撤回正在使用的证据，二次检查使普通请求返回 409，已打开的流以 `error` 结束，未发出原证据。记录在 `.runtime/bizatlas-v2/assistant-search-r81.log` 及同名 `-receipt.json`。

## 旧会话恢复与授权

在独立 `bizatlas_v2_assistant_history_*` MySQL 执行 `v2/assistant-service/migrations/V001__assistant_history.sql`，按原值复制 R81 的会话和回合。核对 UUID、所有人、问题及答复摘要、顺序和时间。原所有人通过实际 Gateway、已绑定 JWT 和独立助手连接回读 16 个会话及 16 条回答，其他空间成员的列表为空，直接请求原会话返回 404。

在隔离权威库撤回一项实际使用的来源后，历史仍能显示原问题，原回答隐藏且数据库摘要保持一致。停止权威进程后网关受控返回 503，未披露会话标题或问答。标准流工具协商继续通过。运行证据在 `.runtime/bizatlas-v2/assistant-history-r81.log`、同名 `-receipt.json` 以及 `assistant-history-mcp-regression.log`。 [接口](CONTRACTS.md#助手历史回读)

## 会话写入与追问

在单独助手库追加 V002 和 V003。真实 MySQL 已核对并发同键创建、归档、异参拒绝和跨账号隔离。撤去审计写权限后创建和归档均回滚，恢复后只产生一条创建及一条归档审计。首轮冷启动网关先超时，查实际库确认创建和审计已提交，调高该路由预算后，下一轮对同一 UUID 重试取得相同回执。

通过真实 Gateway、Elasticsearch、MySQL 权威和 Qwen3 生成 EAM 备件回合。原调用仍在模型返回通道等待时，同 UUID 重放被拒；实际模型只调用一次。保存后的回执可在助手重启后按原键读回。追问的实际模型输入带有本会话此前问题。实测过期执行权能够恢复，模型运行中归档返回 409 且未保存新回合。原 R81 的 16 条回答逐行摘要仍一致。运行证据为 `.runtime/bizatlas-v2/assistant-session-write-r81.log`、`assistant-turn-write-r81.log` 及各自 `-receipt.json`。 [契约](CONTRACTS.md#助手历史回读)

### V2 浏览器会话历史

V2 `/assistant` 工作区启用 `VITE_BIZATLAS_V2_READING`、`VITE_BIZATLAS_V2_ASSISTANT_HISTORY` 与对应 Gateway 读取开关，并启用参考及助手路由。写入另启用 `BIZATLAS_V2_WEB_ASSISTANT_HISTORY_WRITE_ENABLED` 及助手写入开关。隔离历史库按顺序应用 V001 到 [V004 改名审计](../../../v2/assistant-service/migrations/V004__assistant_session_rename_audit.sql)，专用写账号需要新审计表的 SELECT 和 INSERT 权限。 [接口契约](CONTRACTS.md#助手历史回读)

在隔离 R81 MySQL 复制的 16 个会话、Keycloak、Gateway、Authority、Assistant、Search 及本地 Ollama 上验收。Chromium 显示旧答与精确引用，异主拒绝、只读账号看不到写控件。两次改名、同键重放、旧标题冲突、缺少 CSRF 和审计写权限撤销后的事务回滚及重试均通过。一次真实本机续问持久化，重复回合返回既有结果。该次模型返回 `INSUFFICIENT_EVIDENCE`，验证范围为续问和历史恢复。撤回依据后只保留原问题，归档后会话移出活动列表，所有人仍可打开深链。回执为 `.runtime/bizatlas-v2/business-closure/assistant-history/browser-186f2041/browser-receipt.json`。

重启 Assistant 与 Authority 后再次读取归档会话、V2 新回合与撤回的空答案，原 16 条回合的存储摘要保持一致。重启核对见同目录 `restart-receipt.json`。

## 私有会话库备份恢复

对产生上述业务回执的独立 V2 MySQL 执行 `mysqldump --single-transaction --quick --no-tablespaces --set-gtid-purged=OFF`。将四张表压缩到受限本地文件，解压复核并恢复至另一个空演练库。原库和恢复库的 DDL 与按主键排序的全部行摘要逐表一致。

恢复核对包含 17 个会话、16 条 V1 回合、3 条 V2 回合、2 条会话审计，以及 3 个成功和 1 个失败的生成请求回执。压缩备份为 10,422 字节，导出至恢复提交共 10.68 秒。这是小样本和本机演练的实际耗时。证据为 `.runtime/bizatlas-v2/assistant-history-restore-r81.log` 及同名 `-receipt.json`，原备份仅保留在受限本机目录。 [切流预演](MIGRATION_PLAN.md#切流预演与回退顺序)

## 模型提供方与实验重排

通过 Spring AI 2.0.3 将 DeepSeek 和 Ollama 接入同一问答选择接口。两个经用户授权的付费请求仅提供构拟问题和构拟证据，通过真实 DeepSeek `deepseek-flash` 验证普通响应和供应端流式生成，各返回精确引用及模型 Token。普通请求 170/5，流式 173/5。按配置的 USD 费率估算合计 0.0001149 美元。进度流返回三个阶段事件和一个已复验的答复。配置费率按公开峰时且未命中缓存的价格估算，供应商账单独立核对。原始回执 `.runtime/bizatlas-v2/product-model/deepseek-live-receipt.json`。 [供应商费率](https://api-docs.deepseek.com/quick_start/pricing/)

重排在助手路径单独启用，使用独立回环地址、模型名称、最多 16 条候选和 18 秒模型预算。知识权限判定由搜索和权威服务提供。使用实际 R81 权威 MySQL、Elasticsearch 及本机 Ollama，PLM 工程变更与 WMS 波次拣配各选用 16 条已授权候选，实际采用的排序耗时分别为 6.48 秒和 6.71 秒，整请求为 14.90 秒和 12.48 秒，均返回精确引用。此前模型超时试验按原顺序复验前四候选并返回权威引用。上述两题为接入验证，搜索迁移继续按冻结集和独立留出门禁。原始回执 `.runtime/bizatlas-v2/product-model/real-business-delivery/receipt.json`，排序耗时见同目录 `assistant18825.log`。 [冻结搜索质量](SEARCH_VERIFICATION.md#三类检索的验收依据)

同一 R81 数据、权威账号与模型复跑四道既有独立留出题。关闭重排时在服务端直连耗时 5.30–7.71 秒。开启后经网关耗时 13.01–18.87 秒，四题均实际采用重排，助手返回的前四证据两组均为 0/4。耗时包含不同入口的开销，四个样本不用于估算 p95。结果保留在 `.runtime/bizatlas-v2/product-model/independent-holdout/receipt.json`。实验开关继续默认关闭。 [题集](search-holdout-r81.json)

## 模型工具调用

应用以 Spring AI 原生工具定义请求本机 Ollama 选择，只执行一次已获准的实际读取。图谱路径、确定性计算复用同一份 MCP 用例，知识搜索和项目修订使用原有服务契约和调用者 JWT。模型结果约束为允许列表内的名称及必需参数。实测模型选择 R81 知识检索并回读四条精确版本。缺少工具入口 scope 返回 403，选择无权项目工具返回 400，要求删除知识返回 `NEEDS_INPUT`。自动测试覆盖重复键、批量及未知工具。 [Spring AI 工具](https://docs.spring.io/spring-ai/reference/api/tools.html)

隔离 R81 数据恢复后，真实 Qwen3 经 Gateway 选择图谱、规划和公式工具。Neo4j 回读 R81 PLM 至 BOM 的两跳精确路径，MySQL 规划服务回读当前所有人在 R67 项目中的第 1 次修订，R81 确定性公式计算计划 75 除以可用产能 120 得 62.5%。缺工具 scope 返回 403，超长输入返回 400。回执在 `.runtime/bizatlas-v2/business-closure/assistant-answer/{tools-14f3f253,formula-8174d0f0}/receipt.json`。浏览器综合问答的多工具编排和全角色业务验收仍待完成。

本轮增加显式多工具读取。Spring AI 模型由测试控制，验证搜索、两端点图谱、确定性计算的三工具选择，以及指定项目修订的指令。超过调用上限、重复工具、无权选择和类型不符的计划均被拒绝。运行时逐项使用当前 JWT，并在工具前后检查同一精确发行和策略修订。证据 `.runtime/bizatlas-v2/business-closure/final-acceptance/assistant-multi.log`。多工具结果的端到端业务答案、全角色及真实独立题仍待验。 [接口](CONTRACTS.md#助手自动全文取证)

## V2 浏览器生成与停止

`/assistant` 使用私有会话的流式生成。浏览器在权限及生成结果复核期间仅收到阶段，最终收到已保存回合。停止先写入该回合的终态，本实例中断活动执行。原命令重放停止成功，停止后的同一回合 UUID 无法生成，已保存回合继续可读。

隔离 R81、Keycloak、Gateway、Authority、Assistant、Elasticsearch、真实 Ollama 和 Chromium 验证中文进度、实时停止、缺 CSRF 和异主拒绝。停止后可修改问题并提交。真实本机续问成功保存一个回合，原键重放和刷新均读回同一结果。SQL 核对一条 `CANCELLED`、一条 `SAVED` 及 17 条回合记录。模型回执为 `INSUFFICIENT_EVIDENCE`，仍按既有业务答案指标验收。日志为 `.runtime/bizatlas-v2/business-closure/assistant-history/stream-and-home-final.log` 的流式部分。

### 带原文的业务解读

本机问答可在隔离环境用 `BIZATLAS_V2_ASSISTANT_BUSINESS_POINTS_ENABLED=true` 验证，默认关闭。模型一次生成最多两个业务要点，并从候选摘录选择有编号的连续原文。服务端按所选编号回填同发行原文及精确引用。角色校验、最终来源复查、保存、重放和撤回沿既有会话契约。页面将原文链接到对应发行和知识版本。缺少合格解读时继续交付可读证据；外部模型沿当前取证契约。

隔离 Chromium 在桌面和 390px 宽度显示 R81「APS 排程负荷率怎样计算」的真实 Ollama 解读和精确原文。键盘可聚焦，刷新及原键重放回读同一回合。撤回其中一条来源后，服务端隐藏该回答，页面保留原问题。真实 Keycloak 核对异主、只读和缺 CSRF 拒绝，SQL 保留 16 个旧回合，新增一条成功回合及一条取消终态。模型给出了正确公式，也附带了一段无关试排内容。回执及截图在 `.runtime/bizatlas-v2/business-closure/assistant-answer/browser-e62b16f3/`。

评估脚本核对解读引用是否来自已选证据、原文是否连续匹配。使用 `--include-answer-points` 保存可人工复核的解读文字、原文及精确引用。精确匹配证明引用可定位，业务答案是否覆盖问题、保留适用条件及计算正确性需逐题复核。 [评估脚本](../../../v2/scripts/evaluate-reference-answers.py)

真实 R81、Gateway、Search、Elasticsearch、MySQL Authority 与本机 `qwen3:8b` 复跑既有 3 题。预定证据命中 3/3，全部预定证据选齐 2/3，3/3 生成了可定位原文的解读，样本 p95 为 17.950 秒。完整业务答案人工核对为 0/3。领退料和直接维修成本算对 5 件、430.50 元，遗漏生产验收条件。退料差异题未正确处理超退。模型成本题写出算式，未算出 0.02068 元或处理结果未知的重试。逐题回执 `.runtime/bizatlas-v2/business-closure/assistant-answer/quality-2b3a8718/existing.json`。

隔离 MySQL 恢复后，用当前显式启用的制品重跑四道独立留出。预定证据在检索前四、助手引用中均为 0/4，HTTP 错误为零，样本 p95 为 16.950 秒。三题生成了可定位原文的解读，人工核对四题均未完整回答。机床报修题返回证据不足，跨部门审批题遗漏组织变更时的授权依据，线索题引入无关合同内容，备件退料题引用无关团购口径。逐题回执 `.runtime/bizatlas-v2/business-closure/assistant-answer/holdout-96857e1f/independent.json`。本机解读继续默认关闭。

## 浏览器取证迁移

沿用 V2 OIDC 预览会话、CSRF 和现有设计系统。Gateway 用服务端会话保存的用户访问令牌调用 V2 助手。实际 Chromium 以 Keycloak PKCE S256 登录后，在桌面和窄屏提交 R81 的 PLM 工程变更问题，获得三条精确引用。缺少 CSRF 和缺少读权限分别返回 403。助手进程停止时返回 503，页面保留输入。测试回执和截图位于 `.runtime/bizatlas-v2/product-model/browser-final/`。常规助手入口、会话页面与全角色验收见迁移统计。 [产品业务迁移统计](PROGRESS_STATE.md#产品业务迁移统计)

## 冻结题证据召回

Java 异常治理后，隔离环境使用真实 Gateway、Search、Elasticsearch、权威 MySQL 和本机 `qwen3:8b` 复验 R81。原有 3 题前四召回及助手前三证据均为 3/3，全部预定证据选齐 2/3，回答 p95 为 9.897 秒。四道独立留出均未检索到预定证据，助手的预定证据命中仍为 0/4，回答 p95 为 6.115 秒。七题共 5,529 输入和 83 输出 Token，HTTP 错误为零。该结果衡量取证和筛选，答案正确性仍需按业务判断逐条审阅。完整回执见 `.runtime/bizatlas-v2/l5-specialty-assistant-verification/{legacy,independent}.json`。

使用冻结题原文、预先登记的证据和各题指定的发行。R73 与 R80 在隔离环境分别安装 2,136 和 2,261 张原知识卡，R81 使用已核验的 2,327 张全文基线。每题经实际网关分别查询前四条候选并调用助手，用精确版本核对最多三条返回证据。 [运行脚本](../../../v2/scripts/evaluate-reference-answers.py) · [R73 题集](../bizatlas-v1/business-acceptance/holdout-r73-frozen.tsv) · [R80/R81 题集](../bizatlas-v1/business-acceptance/answer-holdout-r81.json)

| 冻结范围 | 题数 | 前四候选至少一条预定证据 | 助手至少一条预定证据 | 助手选齐预定证据 |
| --- | ---: | ---: | ---: | ---: |
| R73 固定题 | 8 | 0 | 0 | 0 |
| R80 留出题 | 1 | 1 | 1 | 0 |
| R81 留出题 | 3 | 3 | 3 | 2 |

R73 八题在 V1 同发行、同题集的历史回执为前四 2/8、前六 4/8。R73 的 16 个预定证据均能在 V2 全文索引精确回读，当前排序多召回相邻场景而遗漏指定证据。R80/R81 四题共使用 3,649 输入与 55 输出 Token，四题均有指定证据，只有两题选齐。以上指标衡量证据召回与筛选。完整业务答案、业务条件和计算正确性仍沿各自验收集验证。R73 召回差距列入切流门禁。 [V1 逐题回执](../bizatlas-v1/business-acceptance/results-f02-r81.json)

对全部 2,136 张 R73 知识卡做离线汉字片段诊断。试验排序的标题与示例正文前四为 1/8，加入同版本的知识摘要和适用范围后仍为 1/8。摘要改动未进入在线排序。该诊断的逐题结果保存在 `.runtime/bizatlas-v2/reference-metadata-r73-analysis.log`。

按 R73 冻结目录核对题集预登记的模块，八个模块均存在，各模块均包含该题两条预定证据，共 16 条。每个模块列有 13 至 43 张卡。目录核对回执为 `.runtime/bizatlas-v2/reference-module-r73-diagnosis.log`。

使用真实 Elasticsearch 和本机 `nomic-embed-text` 在相同发行上比较三条候选路径。两条试验路径都保留全库查询的前两条，在各自前三个模块的精确成员中补至四条。

| 检索输入 | R73 正确模块前 3 | R73 证据前 4 | R80/R81 证据前 4 |
| --- | ---: | ---: | ---: |
| 全库全文查询 | — | 0/8 | 4/4 |
| 全文召回模块并补充成员 | 2/8 | 1/8 | 4/4 |
| 全文及向量召回模块并补充成员 | 3/8 | 1/8 | 4/4 |

单独在每题预登记的正确模块内查询，模块内全文排序前四为 4/8。模块识别和模块内排序均有缺口。本次试验独立于网关运行，直接读取隔离索引。逐题对照见 `.runtime/bizatlas-v2/reference-module-ranking/receipt.json`。

在相同隔离索引上，本机 `qwen3:8b` 把 12 个原问题改写为通用业务关键词，实际使用 1,652 输入及 537 输出 Token。保留原文命中的前两条，再从改写后的全库或模块成员查询补候选，两种做法在 R73 分别为 1/8，在 R80/R81 均为 4/4。改写命中的题与上面的模块试验不同。观察结果后把两路各取一条合成，R73 为 2/8。该数值只用于提出候选方案，需要独立题集、全链路证据及并发复验。单机交替加载生成和向量模型时曾触发 30 秒请求超时，分开完成改写后以已加载的向量模型复跑成功。 [试验范围](SEARCH_VERIFICATION.md#参考知识全文基线)

改写及合成结果保存在 `.runtime/bizatlas-v2/rewrite-receipt.json` 和 `.runtime/bizatlas-v2/reference-module-ranking/posthoc-combination-receipt.json`。

逐题结果为 `.runtime/bizatlas-v2/v2-answer-evaluation-r73-bm25-before.json`、`v2-answer-evaluation-r80-holdout.json` 和 `v2-answer-evaluation-r81-holdout.json`。汇总为 `v2-answer-evaluation-summary.json`，R73 精确证据回读为 `reference-ranking-r73-analysis.log`。

## DeepSeek 统一运行与候选草稿

本节为当前运行证据。前述本机模型、Nomic 和实验重排为历史对照。当前 V2 生成由 Assistant 统一经 Spring AI 调用 DeepSeek。未配置外部访问或缺少相应用途时保留权威检索及确定性解释。助手按当前 JWT scope、精确证据和调用上限执行。公开 SSE 保留进度、最终引用校验和停止。Tool Calling 入口提供单工具及显式多工具读取，综合业务答案和独立留出质量沿原门禁。 [工具契约](CONTRACTS.md#助手自动全文取证)

实际回环 Assistant 在已获准构拟材料上调用 DeepSeek `deepseek-flash`，返回固定 JSON 字段。无外部模型 scope 为 403，有 scope 且无本次许可为 400。另用真实 Production 加隔离 MySQL、受控助手接口验证原键重放只调用一次，生成 E0 待核草稿，关联来源前后复核，等候期间撤权和畸形响应均不新增草稿回执。实测日志位于 `.runtime/bizatlas-v2/business-closure/remote-ai/assistant-draft-synthetic.log` 和 `.runtime/bizatlas-v2/business-closure/parallel-l5/production-remote/api-fb0941a9/receipt.json`。独立留出在原运行的完整正确答案为 0/4，本轮真实供应商回执采用构拟材料，真实业务样本和账单继续验收。

独立合成规划题经过真实 DeepSeek 选择 `read_project_revision`，调用隔离的固定接口一次并得到已知修订，无外传 scope 时返回 `NEEDS_INPUT` 且无下游调用。该样例只验证模型工具协议、授权及精确参数执行。回执 `.runtime/bizatlas-v2/business-closure/remote-ai/deepseek-tool-synthetic.json`。

当前 Assistant 的普通问答和 SSE 均使用真实 DeepSeek 验证，输入及精确引用均为构拟。普通用量为 168/5，流式用量为 168/5（输入/输出 Token）。普通、SSE 及无外传授权的检索回退各完成两次精确依据读取。回执 `.runtime/bizatlas-v2/business-closure/remote-ai/deepseek-answer-synthetic.json`。

## 构拟业务题与资源采样

通过真实 Spring AI 和 `deepseek-flash` 验证缺货收货、部分退款、工单版本三道构拟业务题，其中一题经 SSE。三题均覆盖预置的两项业务规则并返回精确版本和原文引用。无模型 scope 时返回 `RETRIEVAL_ONLY`。本轮总计 843 输入、149 输出 Token，按峰时无缓存公开费率估算 0.0004317 美元。用量来自供应商回执，账单尚无回执。单独启动的 Assistant 在本机以 `-Xmx192m` 和两个逻辑处理器演练，预热前 RSS 230.2 MiB，三次真实调用后 245.5 MiB。两点采样不计入整套 V2 容量验收。业务问题、检索候选和权威回执均为构拟。真实 R81 独立留出及综合多工具门禁仍待验。回执 `.runtime/bizatlas-v2/business-closure/remaining-four/assistant-03fad4a9/receipt.json`。 [DeepSeek 模型和费率](https://api-docs.deepseek.com/quick_start/pricing/)

## 多工具故障降级

显式启用部分证据时，查询成功、图谱路径缺失及计算超时可在同一个回执中分别表达。服务端重查精确发行和权威策略修订后才披露成功结果。工具 401、403、输入失效或策略修订变化仍中止整个批次。缺失和暂时不可用项统一提供工具名与稳定编码。

本轮用受控 Spring AI 模型验证工具计划，新增回归覆盖图谱缺失、计算超时、部分结果的响应脱敏、403 中止、原整批语义及全失败。真实供应商和 Schema 配置沿已经核对的 DeepSeek 路径。本轮保留既有真实答案基线 0/4，未重跑真实 DeepSeek 质量验收。Maven 回执位于 `.runtime/bizatlas-v2/product-completion/full-java.log`。 [工具契约](CONTRACTS.md#助手自动全文取证)


## 关系问答与历史回放

同一问答回合组合关键词候选、精确知识正文和当前授权图谱关系。直接引用优先锁定所选发行。已保存的主动追问从本会话近期问题取得精确端点。图谱不可用或路径撤回时，历史仍返回已获授权的卡片证据，原路径停止披露。

隔离 Assistant 使用实际 MySQL 保存两次回合，通过受控合成 Authority 与 Graph 接口完成直接引用、追问、关键词加图谱、重复回执、图谱失联及撤回。实际 DeepSeek 只收到构拟问题与摘录，普通综合问答耗时 1,945 ms，307 输入 Token、51 输出 Token，返回原文引用和已核关系。样例覆盖知识与图谱组合，规划和计算沿既有独立工具接口。真实留出完整答案仍为历史 0/4。回执 `.runtime/bizatlas-v2/product-completion-phase2/assistant-conversation-a8571ede/receipt.json`。

## 规划与复算进入对话

真实 Assistant HTTP 和隔离 MySQL 使用构拟分拣用例，组合项目修订、确定性公式、规则条件、图谱及精确知识。Authority、Planning 和 Graph 在本轮使用受控接口。计算按精确引用输出 `14`，单位为个，同时交付标签核对条件。保存后重试同一命令仍取原回合。撤掉项目读取权限，回放隐藏原规划目标，计算和仍获准披露的图谱可继续读。撤回图谱关系的旧回合亦照原规则停止关系披露。

Chromium 用实际隔离 HTTP 回执在 1280 和 390 像素验证结果、规则条件、带发行的精确引用、键盘焦点和失权状态。显式项目与数值复算留在本地，本次回执的外部模型字段为空。该工程证据覆盖工具结果和披露行为。综合模型工具选择、真实数据的独立答案及全角色验收仍待实测，历史独立结果为 0/4。回执 `.runtime/bizatlas-v2/engineering-closure/assistant-conversation-682d578c/receipt.json` 与 `assistant-browser.json`。

## 六类测试主体的本地助手验收

本轮将对话的本地输入边界应用到单工具、多工具、图谱解释及目录命令入口。获授外部模型 scope 的调用者带项目标识、公式或原始复算值时，继续按现有本地路径处理，模型工具选择入口返回待补充信息。受控测试覆盖授权的普通问题和各类本地输入。真实 DeepSeek 调用 0，独立答案质量仍待具名评审。证据为 `.runtime/bizatlas-v2/concentrated-acceptance/assistant-verify.log`。

实际 Assistant 与 MySQL 会话库接入受控的构拟检索、权威、图谱和规划回执。六类主体逐一以获授及缺少助手 scope 的令牌调用，获准时能取得同发行的知识及图谱依据，缺 scope 时拒绝且无下游取证。异主读取私有历史被拒。沿同一对话验证规划修订 2、确定性计算 14、知识与图谱合成、同键重放及实时失权。共 22 项 HTTP 回执，MySQL 持久化三个实际回合。单次进程采样约 295 MiB RSS，测试 JVM 堆上限 224 MiB。这组回执用于软件权限和本地工具链，真实模型综合答案与独立评分继续等待资料和外发授权。回执为 `.runtime/bizatlas-v2/independent-acceptance/assistant-conversation-65902ee2/receipt.json`。


### 多工具计划与独立引用回读

模型选择中的图谱端点、项目 UUID 和修订、公式精确引用及输入容量，在第一项工具读取前一并检查。授权仍由每项业务服务按原身份复核。局部依赖不可用的降级、历史回放复验和现有只读范围继续沿既有规则。回环和模型边界回归验证无效后续工具不会触发前一项读取。

明确给出公式及数值、本人项目修订、图谱端点或具体知识版本时，助手在本地选择只读工具。权威答复复用当前调用者令牌及精确发行，重复或不明确的项目修订、公式字段不会作为工具输入。关系回执最多三跳，候选不命中时在同一三秒预算内继续尝试，环路和关系方向异常禁止披露。定向 Java 测试验证本地计划、权限允许列表、十进制数值、候选补查及图谱回执校验。真实供应商调用为零。回执见 `.runtime/bizatlas-v2/ai-business-tools/`。

构拟独立入口支持显式精确引用及合法四项本地回退。使用同一发行和获准角色回读精确探索正文，记录实际前三的可读证据，失权和不可读结果不计分，失败回执不可进入逐题评审。本轮未发送真实 DeepSeek 请求，历史独立完整答案仍为 0/4。 [逐题复核](INDEPENDENT_EVALUATION.md#逐题复核入口)


## V2 双模型路由与浏览器

Spring AI 2.0.3 本机受控适配覆盖 OpenAI 同步和 SSE，SSE 保留供应端用量回执。授权用途、凭据、区域及输入摘要不匹配均在发送前拒绝，成功发出和未知结果均按请求预算预占。通过具名独立检查定位并修复供应商重定向跨主机，复现实验只触达配置的第一个端口。隔离浏览器按真实 Keycloak、Gateway、Assistant、Authority 和独立 R81 数据验收模型偏好、管理台、回合保存和来源复核。正式质量指标仍适用。 [验收与证据](AI_SPECIALTY.md#工程验证)

## R81 缺证与结构化业务答复

在隔离环境以实际 Assistant HTTP JAR、独立 OIDC 及受控检索和权威下游复跑 R81 原 37 道开发题。明确缺少具名原件的 3 道题均返回 `INSUFFICIENT_EVIDENCE`、可操作的补证说明及空引用，另外 34 道仍提供检索证据。保留 SSE 缺证、调用作用域 403、权威 403/503 的行为。此轮 40 次受控检索、74 次受控权威回读、真实供应商零次。 [运行方式](INDEPENDENT_EVALUATION.md#r81-逐题对照)

部分退款样例以构拟政策在 Spring AI 的普通和流式路径验证四条答点，覆盖商品券条件、店铺券原分摊、平台券适用政策和重复回执的异常处理。每条都回读同发行、同版本和权威摘录码点区间。无效位置、剪断原句、数值或单位变化，以及已识别的比较符和上下限反转均触发降级。结构化字段由应用校验。无已核验完整答案的真实供应商质检仍待授权与评分。

回退状态可以携带稳定原因。若供应商已返回 Token 后输出被应用拒绝，失败用量由 `attemptedModelUsage` 单独记录。应用每家供应商最多并发两个请求并在预占前限载，受控并发测试验证第三个请求未写账本且未发出、前两次结束后可恢复调用。已有真实业务样本的账单对账继续待验证。 [契约](CONTRACTS.md#助手自动全文取证) · [真实账户签收](MODEL_AUTHORIZATION.md#真实账户首轮签收)

真实 R81 隔离链路另测了当前 Keycloak、Gateway、Search、Elasticsearch、Assistant 和 MySQL Authority。原 37 题对照中，命中至少一条预期引用从 15/34 至 27/34，选齐从 5/34 至 11/34。旧版 37 道均为检索回退，候选为 34 道检索回退及 3 道具名缺证。候选 136 条引用及 54 项预期证据均以同一读者成功精确回读，两个确定性算例通过，SSE 或 HTTP 错误为 0。候选首条进度与最终完成 P95 分别为 127.50 和 416.76 毫秒。模型首 Token 和完整生成质量没有本轮实际样本。对照目录见 [AI 专项续批](AI_SPECIALTY.md#r81-实际模型与检索质量续批)。

## R81 可信金额与缺证回归

实际隔离 Chromium 在 1280 和 390 像素打开 R81 业务助手。提交 D06 后，SSE 进度先交付状态，最终回合一次交付 Java 的 10 元、15 元分摊和 75 元试算基数。应退、实际退款及到账继续待确认。点击精确依据可打开 `rule.coupon.line-allocation@1`，刷新后回放同类型回执，异主读取拒绝。构拟退款结果由本地工具产生。证据在评测工作树 `.runtime/bizatlas-v2/semantic-evaluation/normalized-6013cae4/`。

复审版缺证三题均在本地请求具体材料，补证判据 6／6，未知发行 404，无空间授权 403。受控测试确认空证据和业务净额类型不进入不受约束的生成，模型选句及历史回放只披露等同原文的权威引文。真实模型与领域人工评测见[本批专项](AI_SPECIALTY.md#r81-全库语义和可信答案)。

真实评测发现即使原句可定位，也可能引入其他案例的数值。新增问答披露与历史回放的算例适用性校验，检查可明确识别的数值示例、算式、题面同单位数量冲突和相邻台账数量。明确通用业务阈值、政策比例和版本编号继续由原规则处理。将 32 份原回执与冻结来源在本地重放，7 题以 `EXAMPLE_SCOPE_MISMATCH` 保留引用并降级，16 题保留可披露原句，另 9 题原回执无答点。重放使用已有模型结果，通用语义及最新完整答案率待新评测。

## V2 会话记忆隔离验证

MySQL 8.4.13 与实际 Assistant HTTP/SSE 在隔离环境走现有会话。验证会话启停、清空世代、启用前历史读取限制、动态窗口与压缩摘要、本地词法查询、异账号和异空间、SSE 同键回放及重启。分别卡住历史详情、同键重放、内容补缺的末次权威身份复核，在清空后分别隐藏旧答复、隐藏旧答复及拒绝交接。清空时在途问答返回 409。原 V1/V2 构拟存量先写入旧版表结构，迁移后逐条摘要保持一致。独立 Search 契约验证有 Embedding scope 和有效配置时专用记忆入口仍不发送 Embedding。Authority/Search 回环 HTTP 和浏览器契约夹具保留与真实 MySQL 的证据区别。 [阶段及证据目录](AI_MEMORY.md#检查点)
