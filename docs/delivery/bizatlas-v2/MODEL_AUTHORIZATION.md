# 外部模型字段与评估预算审批

本轮新增外发额度为 0。审批按服务、用途、知识精确版本、字段、处理区域、预算及有效期逐项确认。候选 E2 原文、私有项目和独立题的答案表保留在本地。用户隐私、企业内部资料、密钥、身份令牌、账户凭证及未授权私有项目数据禁止作为模型载荷。公开来源的访问许可和模型处理许可分别核定。

| 服务及用途 | 本轮代码与建议批准的最小字段 | 区域及账单待确认 |
| --- | --- | --- |
| DeepSeek · 生成业务答案 | Spring AI 向 `api.deepseek.com` 发送系统指令、必要脱敏问题、受控历史问题，以及获准候选的序号、标题及短摘录。只读工具路径另有已登记工具名、参数结构及适用的受控参数。规划修订、计算原始输入、凭证和鉴权留在本地。候选草稿单独授权。 | 官方公开政策说明个人数据可由中国境内服务器处理和存储。需从实际 API 账户条款确认请求数据区域、保留、训练使用与删除设置。 [模型及价格](https://api-docs.deepseek.com/quick_start/pricing/) · [公开隐私政策](https://cdn.deepseek.com/policies/en-US/deepseek-privacy-policy.html) |
| 百炼 · 目录 Embedding | `text-embedding-v4`、1024 维。装载发送获准模块的标题加摘要，在线仅发送必要脱敏查询。版本、分类过滤及索引指针为本地归属。 | 部署默认域名为北京。代码还识别新加坡、香港及对应的工作空间专用域名。审批需填明账户、工作空间、域名、数据存储区域和服务部署范围。 [端点与部署范围](https://www.alibabacloud.com/help/en/model-studio/regions) · [Embedding 价格](https://www.alibabacloud.com/help/en/model-studio/text-embedding-v4) |
| 百炼 · 专业重排 | `qwen3-rerank` 已有构拟离线对照，V2 在线保持关闭。单独批准脱敏问题和经授权的候选短片段；仅按顺序或本地关联编号匹配回执。正文全量和私有资料不可发送。 | 北京与新加坡分别选定实际工作空间和服务范围。 [重排价格](https://www.alibabacloud.com/help/en/model-studio/model-pricing#reranking-model) |

## 建议首轮上限

以 2026-12-04 查阅的公示美元价、无缓存折扣、无促销、不含税费计算。账户币种、实际价格、工单额度以批准时账户核对为准。

| 用途 | 用量控制建议 | 一轮评估估算上界 | 单次 / 单日 / 每轮独立评估费用上限建议，USD |
| --- | --- | ---: | ---: |
| DeepSeek Flash | 单次至多 8,000 输入及 1,200 输出 Token，单日 50 次，总计 200 次。峰时无缓存输入 USD 0.30、输出 USD 1.20／百万 Token。每个模型请求计数，含多阶段工具选择及重试 | USD 0.768 | 0.004 / 0.20 / 2.00 |
| 百炼 Embedding | 一次获准目录装载加查询，单次最多 10 项、4,000 输入 Token，单日 100 次，总计 250 次且累计不超过 1M Token。北京 USD 0.072、新加坡或香港 USD 0.070／百万输入 Token | USD 0.072 | 0.001 / 0.05 / 0.50 |
| 百炼重排 | 单次至多 20 片、合计 6,000 输入 Token，单日 50 次，总计 200 次且累计不超过 1.2M Token。北京 USD 0.069、新加坡 USD 0.10／百万输入 Token | USD 0.12 | 0.001 / 0.10 / 0.50 |

启用前在受限试运行入口设置用量统计、最大请求数和硬停。现有网关限流和 Token 成本计量用于观测，账单硬停需账户限额或独立批次调用控制；缺硬停保持外发关闭。使用独立密钥按用途签发，由部署方注入，并核对结束时按区域、模型和时间汇总的账单。推荐尝试一次相同请求超限、区域错误、授权缺失和超时后的词法或本地降级。

## 首轮发送边界

题面在隔离入口发送前由评审人登记脱敏副本。删除人名、手机号、邮箱、地址、真实单号、企业名、内部项目定位、链接访问参数和凭据。需要计算的业务数值改用构拟值，真实数值和复算入参留在本地。引用白名单按本次批准的 `知识 ID@版本`、来源许可和用途生成。占位替换后仍能回识身份、来源许可不明确、包含内部资料或无法判定地域时，整条留在本地。原评分答案、完整工单和附件、数据库连接串、调用者 JWT、私有会话和企业合同禁止外传。

DeepSeek 首轮可只批准公开且另获处理授权的 R81 短摘录、公开通用说明和脱敏测试问题。规划与复算的原问题由本地处理。百炼 Embedding 首轮按同一筛选只装载批准的标题与摘要，查询使用脱敏副本。Rerank 仅允许相同范围的短片段和脱敏题面，批次摘要与业务 ID 留在本地。检查账户条款和部署配置后登记 DeepSeek 的实际请求处理及留存范围。百炼分别填静态存储区和推理部署范围，新加坡公开模型页标注 International，若审批仅允许新加坡推理，须先核对专用工作空间能否满足。 [百炼区域与推理范围](https://www.alibabacloud.com/help/en/model-studio/regions)

现有代码提供 scope、许可用途、部分私有输入拦截和成本观察。逐题脱敏、白名单及三个费用硬停均须在已批准的评测入口核实后启用。生效日按账户时区结算，同用途重试、重复请求和构建索引都计入上限。日常开发仅使用确定性工具及受控模拟模型。

| 授权输入 | 由批准人填写 |
| --- | --- |
| 各服务可启用的用途与模型 | 待确认 |
| 部署域名、账户工作空间、数据驻留及处理范围 | 待确认 |
| 许可的 R81 版本、字段、脱敏方式及来源许可 | 待确认 |
| 输入、输出 Token、单次／单日／总量和账单硬上限 | 待确认 |
| 保留和训练设置、结束时间、账单回执与停用责任人 | 待确认 |

部署签收时填写 DeepSeek 的 `BIZATLAS_V2_DEEPSEEK_MODEL=deepseek-flash`、每百万输入和输出计费配置、模型授权 scope 及对应入口开关。百炼填写 `BIZATLAS_V2_SEARCH_EMBEDDING_ORIGIN`、获准索引与 1024 维、区域及模型 ID。Rerank 保留候选，评估签收后核对模型、区域、片段和用量，线上继续关闭。凭据通过部署环境注入。DeepSeek 输出已有应用上限，估算表按审批上界预留。额度闸门及账单控制需账户或独立评测入口核定。 [配置字段](../../../v2/.env.example)

独立助手评测先签 DeepSeek 的允许字段和预算即可。百炼向量与重排可独立签收，词法搜索评估沿原授权路径执行。

续批先冻结本地候选和合成测试配置。实际服务账务及数据处理授权仍保持 0。核准单一服务时，在私有部署回执填写服务、区域、唯一用途、可发送版本和字段、令牌及费用硬停、结束日期、授权人及签收记录，并把回执标识填入独立评审的 `modelAuthorization`。DeepSeek、Embedding、Rerank 分别签收。没有真实授权回执时按 `local-deterministic` 运行本地评估，保留实际能力与外部质量的验收结果。 [逐题评审签收](INDEPENDENT_EVALUATION.md#逐题复核入口)

## V2 双模型部署

研发授权允许实现和隔离测试。OpenAI、DeepSeek 和 OpenAI Embedding 的业务外发及费用授权仍为 0。账户可用的 GPT 模型 ID 由部署方在单独获准后核对，登记在 `BIZATLAS_V2_AI_OPENAI_MODEL`。DeepSeek 模型 ID 由 `BIZATLAS_V2_DEEPSEEK_MODEL` 登记。Assistant 使用 Spring AI 2.0.3 及其原生供应商适配器。API Key 只由安全部署配置注入。OpenAI 浏览器需要独立获授 `assistant.model.openai` scope，通用 `assistant.model.external` scope 仍适用。账户区域和保留设置以批准记录与实际服务账户为准。

模型服务默认保持 `BIZATLAS_V2_AI_EXTERNAL_ENABLED=false`。开展批准的隔离调用时，将只读审批文件及已创建的私有预算账本配置为绝对路径。单一有效审批按 `id`、供应商、任务、模型、区域、账户硬额度回执、私有凭据 SHA-256、到期时间和 `payloadSha256` 精确匹配。凭据轮换需要更新审批摘要，保留原授权 ID 和已占额度。每个任务的列举预算包括 `maxRequestsPerDay`、`maxRequestsTotal`、`dayUsd`、`totalUsd`、`inputUsdPerMillion` 和 `outputUsdPerMillion`。审批文件最外层为 `grants` 数组。年度、区域及费率核验采用独立账户记录，账本额度按 UTC 日结算。

审批摘要对 `bizatlas-assistant-egress-v1`、证据绑定、系统指令、实际输入以及按出站次序的工具名、描述和参数 Schema 逐个填写 UTF-8 字节长度（4 字节大端），再拼接对应字节取 SHA-256。普通回答的证据绑定为同一发行号和顺序明确的精确知识引用，以换行分隔。批准时核对这些来源的外部处理许可。会话已有原问题只在本机用于检索上下文。摘要计算和原始材料保存在私有批准环境，浏览器只读取该角色可选的供应商。

每次请求先按输入保守 Token 上界、最大输出及审批费率写入账本，独占文件锁和持久化写入后才发送。超时、取消、输出不合格及供应商用量未知仍占额度。运行实例共享同一个能提供可靠文件锁的持久账本，隔离验收先用单实例。跨主机部署应先落实共享账本和对应账户硬限核验；账本缺失、损坏、锁失败及审批失效时继续本地取证。供应商故障不自动发送同一请求给另一供应商。 [Spring AI OpenAI 适配器](https://docs.spring.io/spring-ai/reference/2.0/api/chat/openai-chat.html)

OpenAI 以 `BIZATLAS_V2_AI_OPENAI_REGION` 选择全球或官方区域域名，配置区域必须与批准记录相同。该域名还需配合实际账户项目的区域资格和已批准模型能力。DeepSeek 按当前已确认的中国境内处理范围登记为 `cn`。 [OpenAI 区域与端点](https://developers.openai.com/api/docs/guides/data-residency)

## 真实账户首轮签收

前批在未注入 OpenAI 凭据时完成公开接口、部署配置及受控上游验证。后续获准的 OpenAI 官方模型目录、账户数据控制、隔离调用与预算证据见 [首轮 OpenAI 验证](AI_SPECIALTY.md#首轮-openai-验证)。DeepSeek 继续单独授权。

| 签收项 | 本轮可执行的最小范围 |
| --- | --- |
| 账户与能力探测 | 分别批准是否允许一次模型目录查询及合成连通测试。OpenAI 按区域项目核对 Chat Completions 及 Embeddings；DeepSeek 单独签收。模型目录仅用于初筛，按实际项目核对同步、SSE、JSON 对象、最大输出和工具选择后才登记生成模型。 [OpenAI 模型列表](https://developers.openai.com/api/reference/resources/models/methods/list) · [DeepSeek 模型列表](https://api-docs.deepseek.com/api/list-models/) |
| 数据驻留与留存 | 填写提供方、项目、授权人、端点、区域、是否允许区域外处理、留存及训练设置、有效期。OpenAI 的区域存储和区域推理支持需分别核对。账单及控制台配置回执由账户负责人提供。 [OpenAI 区域及模型支持](https://developers.openai.com/api/docs/guides/data-residency) · [OpenAI 数据控制](https://developers.openai.com/api/docs/guides/your-data) |
| 生成载荷 | 先列出获准构拟题面和少量精确摘录。每种用途绑定 Prompt、实际问题、同发行精确引用及工具定义摘要。审批文件与最小权限密钥由部署方注入，保持既有模型 scope 和受控试运行入口。 |
| Embedding 载荷 | 默认候选 `text-embedding-3-small`，1536 维。明确具体 R81 可发送卡版本、经批准的切片与查询摘要，先单条验证响应模型、维度和用量。Search 使用独立 `BIZATLAS_V2_SEARCH_OPENAI_API_KEY`、配置摘要、发行及账本，按批次估算并保留输入定位。 [OpenAI Embedding 规格与公示费率](https://developers.openai.com/api/docs/models/text-embedding-3-small) |
| 硬限与对账 | 在账户侧启用实际硬限，登记可核查回执；账户限额生效和账单汇总有时延。应用侧按批准用途预占单日和总量，生成及向量使用各自账本。若批准首轮 OpenAI 总额 2 USD，须把生成、工具选择和向量查询／装载的所有子额度预先分配到各自审批，子额度合计不得超过批准总额。DeepSeek 使用独立额度。收尾按提供方请求数、Token 和账单核对，未知费用保留预占。 [OpenAI 限额及账单说明](https://help.openai.com/en/articles/9186755-managing-projects-in-the-api-platform) |

隔离启用顺序为审批账户与接口、审批精确合成载荷、校验预算硬停、执行小规模调用、再按明确批准的 R81 范围建立独立语义索引。同次对照以 BM25 为基线。Assistant 单实例每家供应商最多两个在途请求，满载在占额前返回；超时、取消和未知结果保留既有预占。运行结束按供应商分别关闭试运行开关并保留账本、回执、候选索引摘要与回退指针。

## R81 规模化隔离审批

历史 24 小时、2 USD 批准限定首轮指定小样。规模化装载、脱敏查询、生成及工具选择各自需要精确载荷批准，已预占和未对账费用继续占额。逐条签收时核对当前 R81 发行成员、许可用途、知识版本、可外发字段和载荷摘要。第三方许可待核项、私有项目、会话、评分表及具名缺证题中的标识保留在本地。

| 用途 | 审批对应范围 | 隔离应用硬停，USD |
| --- | --- | ---: |
| 装载 | 获准的 R81 标题、摘要及精确正文分片。按 `text-embedding-3-small` 输入 0.02 USD／百万 Token 和 UTF-8 字节上界核算 | 0.04 |
| 查询 | 独立审阅后的脱敏题面摘要与同一向量空间。保留每题覆盖分母和排除理由 | 0.01 |
| 生成及工具选择 | 批准的题面、证据摘录、系统指令和登记工具 Schema。按实际出站请求逐次计量 | 0.45 |

用户已批准本次 24 小时隔离评测，三项应用硬停合计 0.50 USD。批准仅覆盖已核字段和脱敏题面，历史启动、生成和向量的旧预占继续保留。实际审批绑定 Global 项目、标准留存、输入输出共享关闭、凭据摘要及本次有效期。账单复核仍由项目负责人签收。首轮 `Global` 和标准留存是当时账户证据，后续调用前按本次实际项目复核。来源许可与产品授权均满足后逐批装载。生产发布另由正式运行负责人签收。 [Embedding 规格与公示价](https://developers.openai.com/api/docs/models/text-embedding-3-small) · [OpenAI 数据控制](https://developers.openai.com/api/docs/guides/your-data)

首轮试验快照 `gpt-4.1-mini-2025-04-14` 的当前公告停用日期为 2027-01-14。隔离评测核对原快照在获准窗口可用，后续选择模型须重新绑定准确模型和载荷。 [OpenAI 模型停用公告](https://developers.openai.com/api/docs/deprecations)

## R81 业务任务对照审批

用户独立批准三题同证据对照、每题每固定模型一次，最高 0.10 USD。当前 Global 项目凭据与已审项目匹配，OpenAI 模型目录精确查得两个固定模型。D05、D30、D31 沿已核准 R81 摘录，发出的题面和摘录与原审批逐字对照，新指令按版本和六次精确载荷重新签收。基线为 `gpt-4.1-mini-2025-04-14`，候选为 `gpt-5.4-mini-2026-03-17`，候选对照使用 low。未恢复为任何正式用途。 [GPT-4.1 mini](https://developers.openai.com/api/docs/models/gpt-4.1-mini) · [GPT-5.4 mini](https://developers.openai.com/api/docs/models/gpt-5.4-mini)

另批准四个独立构拟工具案例，总上限 0.10 USD。供应商只收到构拟题面、指令和核验的只读工具定义，检索、图谱、金额及项目结果留在隔离本机。应用仅预占原批准次数，所有十次出站收到用量，实际发票待核。旧批次两笔未知仍保留占额。该授权仅用于登记的隔离用途，DeepSeek、新记忆外发和正式启用仍须独立批准。 [逐题、工具与费用结果](AI_SPECIALTY.md#r81-业务任务验收与工具编排)
