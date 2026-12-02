# AI 应用平台 · 草稿发布、渠道验收与线上排查

任务池 C01-11，基础发行 R80，候选词表 seed-81。首批覆盖企业内部只读知识助手从准备发布到按原运行回查。验收问题分别由运营、产品、研发提出。运营要定位哪个渠道还在使用旧规则，产品要为发布工作台和运行日志定义角色、字段及恢复状态，研发要区分一次业务结果、多次模型尝试和独立出账。

既有 [应用版本迁移](../../../../knowledge-data/partner-app-version-transition/README.md) 讲外部开发者接入及停旧，[SaaS 用量重放](../../../../knowledge-data/saas-billing-replay-followup/README.md) 讲订阅用量到账单。AI 助手复用原版本和原凭证复核思路，自己的运行层补齐发布渠道的配置归属、节点与模型调用身份、答案引用验收及估算口径。

## 业务能力和首批边界

| 责任台 | 主要对象和岗位动作 | 证据与首批深度 |
| --- | --- | --- |
| 模型服务 | 模型管理员按供方、地域及部署管理接入、配置、路由、限流、备援、预算。看调用路由、状态和报价生效区间 | D1。RAGFlow 官方操作区分聊天模型与嵌入模型供应商配置。LangChain 备援中间件调整目标模型的配置，工作流副作用需单独评估 |
| 知识工程 | 知识运营上传、解析、切片、Embedding、检索、Rerank，核知识索引状态、来源及权限 | D1。在应用发布时把索引是否就绪作为依赖，版本差异和数据处理规则后续独立深化 |
| 应用开发 | 设计人维护 Prompt 模板、结构化输出、Agent 工具与 MCP 接入，编排节点、条件与人工接管 | D1。Dify 画布和工具集成、LangChain4j MCP 分别提供产品与框架视角 |
| 应用运营 | 发布岗维护版本、渠道绑定与历史，质量岗从实际渠道确认验收结果，值班核运行与用户反馈。市场另处理上架、可见范围和版本更新 | D2，首批完成发布、渠道确认、运行日志。市场、自有模板运营及付费上架等待目标渠道证据 |
| 质量评估 | 导入经授权的脱敏评测样本，核事实、引用、规则遗漏、异常和延时。记录评估版本，处理线上抽样反馈与离线回归 | D1。LangSmith 的离线数据集和线上运行评估为不同入口。首批用两次外部渠道新会话和两个答案断言 |
| 商业化 | 费用人员按工作流执行、模型 Token、席位、配额或追踪档位核商业合同。区分平台收入、已知模型估算、账单与毛利 | D1 加一项可复算的估算指标。n8n 按月度工作流执行计量，LangSmith 按席位及 trace 档位，百炼模型推理按场景出账。模型供应商最终账单另核 |
| 治理 | 空间管理员管理租户隔离、日志与凭据、发布权限、导出审计和留存。处理泄漏风险、越权、违规内容和撤权 | D1 加首批发布与日志的角色矩阵。正文日志显示须核留存、授权和字段范围，工具写操作的审批、补偿与审计后续另查 |

## 实读与跨产品差异

2026-12-02 查阅以下公开资料，使用范围为中文释义、原位置回链及原创演练。代码链接固定到本次查到的提交，代表该实现切片。正文、产品截图和官方示例均保留于外链。此批验证将官方操作流程、请求字段与代码分支按相同任务交叉核对。商业版本、合同和真实用户样本待单独核验。

| 产品与材料 | 阅读及核对范围 | 可以复用的产品设计观察 |
| --- | --- | --- |
| Dify，自托管公开工作流文档与代码 | Quick Start 的测试与发布步骤。监控 Logs 页。固定提交 `68609e1` 用 GET 与 POST 查/发正式工作流，恢复历史版本写回草稿。日志的 L58–L68、L138–L172 查询响应和权限检查 | 候选版本与正式版本单列。工作流应用日志以租户及应用取数，带可空版本、状态、耗时、Token。值班页须区分正文访问及元数据 |
| FastGPT，公开操作文档与代码 | 编辑右侧调试区、Save Only 和 Save and Publish、时钟历史、外部渠道新会话。Log details 可按来源查，展开检索、工具及模型。固定提交 `ced5733` 的 `publish.ts` L218–L275 创建版本。`isPublish` 才改变 `publishedVersionId` | 草稿、发布和聊天历史都会影响预览与线上结果。知识文档替换后还要查索引。公开文档列为 PRO 的数据看板按目标套餐核定 |
| RAGFlow 1.0，官方 Quickstart 与 HTTP | 先通过 Model providers 配置聊天及嵌入模型，再建 Dataset，等文档解析，最后开新 Chat。Agent REST 的 `node_finished` 包含错误、耗时和输入输出，可依 `return_trace` 取 trace。固定提交 `4b605f2` 的 `ApplyVersion` 将历史 DSL 写入未发布草稿，保留原历史行 | 检索证据与工作流运行是各自对象。调用取得 trace 并不能据此确定整个版本在另一个渠道生效 |
| n8n 2.0，官方操作及公开实现 | 画布 Publish、确认版本、查看 production executions。帮助中心区分后台发布中的部分触发器失败。固定提交 `c79d7ae` 的 `advancePublishedVersion` 换正式版本，并刷新触发器读取缓存 | 编辑自动保存和生产触发器生效是两步。核 webhook、计划任务等各入口状态。按月执行次数是套餐的商业维度，另有模型费用 |
| Coze 和 Coze Studio | Coze 商业文档的发布与历史入口直接抓取返回页面外壳，本批不将依赖版本和渠道范围入卡。固定提交 `fefb05f` 的 Studio `PublishAgent` L42–L142 验草稿与连接器，保存发布记录并返回独立连接器结果 | 将发布记录和每个渠道结果拆开。开放版实现只能作为本模块设计证据，商业 Coze 商店、审核与渠道适用范围待用获准账户验证 |
| LangChain 与 LangSmith | 固定提交 `f52d748` 的模型备援中间件按尝试清理不匹配的供方配置。LangSmith Trace/Thread 及 Evaluation Lifecycle 文档分别看运行、会话和离线/线上评估。定价页看 seat、trace 和留存项目 | 调用可以有多条子记录，单次完整业务请求必须有根身份。框架并不规定企业发布审批、账单和渠道验收策略 |
| LangChain4j | AI Service Observability 的多 LLM 调用、InvocationContext。固定提交 `b6f4283` 的 ChatModelListener 定义请求、响应和错误回调，流式错误可以重复或发生在响应回调之后。MCP 文档核客户端和可用工具 | 同一业务请求的多个模型调用需要稳定关联。不能直接用监听事件条数统计业务结果。监控界面及存储由构建方提供 |

[Dify 快速开始](https://docs.dify.ai/en/quick-start#step-4-publish-share) · [应用工作流接口](https://github.com/langgenius/dify/blob/68609e1b093ad0675b37c787c1ddca471290158d/api/controllers/console/app/workflow.py#L1314-L1390) · [Dify 日志代码](https://github.com/langgenius/dify/blob/68609e1b093ad0675b37c787c1ddca471290158d/api/controllers/console/app/workflow_app_log.py#L138-L172) · [FastGPT 发布操作](https://doc.fastgpt.io/guide/build/publish/versions) · [FastGPT 日志操作](https://doc.fastgpt.io/guide/build/logs) · [FastGPT 发布实现](https://github.com/labring/FastGPT/blob/ced5733b7494fecbb5fed17e0b2fb078752cab14/projects/app/src/pages/api/core/app/version/publish.ts#L218-L275)

[RAGFlow 模型与建库操作](https://ragflow.io/docs) · [RAGFlow Agent HTTP API](https://ragflow.io/docs/http_api_reference#converse-with-agent) · [RAGFlow 应用版本实现](https://github.com/infiniflow/ragflow/blob/4b605f2db2ef80df9c27275158bdaf73aac89549/internal/service/agent.go#L1756-L1775) · [n8n 工作流发布文档](https://docs.n8n.io/build/understand-workflows/save-and-publish-workflows.md) · [n8n 发布状态](https://support.n8n.io/article/understanding-workflow-publishing-in-n-8-n-2-0) · [n8n 发布实现](https://github.com/n8n-io/n8n/blob/c79d7ae08f398fac468b4adc1044e2556ef1819f/packages/cli/src/workflows/publication/workflow-publication-applier.ts#L945-L960) · [Coze Studio 发布实现](https://github.com/coze-dev/coze-studio/blob/fefb05ff27be1da939612fbf9faf5db62583b8ae/backend/application/singleagent/publish.go#L42-L142)

[LangChain 备援实现](https://github.com/langchain-ai/langchain/blob/f52d748abe5d74780004cdbf5824a79be329e8c5/libs/langchain_v1/langchain/agents/middleware/model_fallback.py#L430-L472) · [LangSmith 运行与追踪](https://docs.langchain.com/langsmith/observability-concepts#traces) · [LangSmith 评估](https://docs.langchain.com/langsmith/evaluation-concepts#evaluation-lifecycle) · [LangChain4j 观测](https://docs.langchain4j.dev/tutorials/observability/) · [模型监听代码](https://github.com/langchain4j/langchain4j/blob/b6f4283db94d891cfea6d735c07177d8bcc7358b/langchain4j-core/src/main/java/dev/langchain4j/model/chat/listener/ChatModelListener.java#L8-L60) · [LangChain4j MCP](https://docs.langchain4j.dev/tutorials/mcp/)

费用与治理材料补充两处实读观察。百炼的审计日志用 Request ID、用量和状态定位请求，记录 Prompt 和 Response 的推理日志需要独立配置，地区有条件。百炼的模型推理账单以 API Key ID、业务空间、模型及用量类别等归集，附加服务、优惠与其他商品各有口径。估算使用本批明确给出的构拟价格，不替代供应商凭证。n8n 和 LangSmith 的计量对象不同，不用平台套餐反推每千 Token 费率。[百炼监控日志](https://help.aliyun.com/zh/model-studio/model-telemetry/) · [百炼账单字段](https://help.aliyun.com/zh/model-studio/bill-query-and-cost-management) · [n8n 定价页](https://n8n.io/pricing/) · [LangSmith 计量页](https://www.langchain.com/pricing)

许可复核按公开文件和提交定位。Dify、FastGPT 附加多租户及标识条件，n8n 主分支所见实现依据 Sustainable Use License，企业文件有独立许可。所读 Coze Studio 源文件标 Apache 2.0，RAGFlow 与 LangChain4j 固定提交的项目许可为 Apache 2.0，LangChain 项目许可为 MIT。BizAtlas 交付仅保存分析、出处和原创构拟素材。改作、再分发、商用托管和界面复用须按实际许可范围另核。[Dify](https://github.com/langgenius/dify/blob/68609e1b093ad0675b37c787c1ddca471290158d/LICENSE) · [FastGPT](https://github.com/labring/FastGPT/blob/ced5733b7494fecbb5fed17e0b2fb078752cab14/LICENSE) · [n8n](https://github.com/n8n-io/n8n/blob/c79d7ae08f398fac468b4adc1044e2556ef1819f/LICENSE.md) · [Coze Studio 源文件](https://github.com/coze-dev/coze-studio/blob/fefb05ff27be1da939612fbf9faf5db62583b8ae/backend/application/singleagent/publish.go#L1-L17) · [RAGFlow](https://github.com/infiniflow/ragflow/blob/4b605f2db2ef80df9c27275158bdaf73aac89549/LICENSE) · [LangChain4j](https://github.com/langchain4j/langchain4j/blob/b6f4283db94d891cfea6d735c07177d8bcc7358b/LICENSE) · [LangChain](https://github.com/langchain-ai/langchain/blob/f52d748abe5d74780004cdbf5824a79be329e8c5/LICENSE)

## 公开运营案例

TUP 在面向内部的知识问答中通过 n8n 连接 OpenWebUI 和知识存储，员工用项目问题替代逐页翻查 Confluence。发布商案例同时报告 TUP 一段 30 日窗口的 1,282 次工作流执行中有 12 次失败，折合 0.94%。样本还包含请假、远程办公等流程，案例未披露知识助手单独的执行次数和答案准确率，可以据此要求运营按应用拆分分母。[TUP 的 Solution 与 Results](https://n8n.io/case-studies/tup/)

Oversee 用 n8n 读取多个工单系统的上下文并整理调查报告，由运营人员判断下一步。案例称工单首次响应时间下降 50%，公开材料未给出观察时间窗或工单分群。这个实例可用于区分人工接管仍保留的辅助模式和自动对外处理两种运营阶段，不能直接用于收益预测。[Oversee 的 Solution 与 Results](https://n8n.io/case-studies/oversee/)

## 构拟运营手册与验收

| 入口与岗位 | 做法 | 失败时先查 |
| --- | --- | --- |
| 应用管理 / 发布与渠道。编辑、发布、业务验收 | 保存候选 v2，查 V2 文档已经入索引。用 Web 与 API 各新建会话，核实际版本、回答、引用及运行号 | 预览 v2 而 API v1，先查渠道绑定和原发布记录。发布响应未知时等待或复查，保存原记录 |
| 运营监控 / 运行日志。值班、费用 | 用 R510 找实际 API v2。P1 无终态，P2 取得符合断言的答案。业务成功计一次，P1/P2 两次模型尝试分开 | 先按上游原请求号追 P1。P2 用量回执重发按原身份去重。估算缺价进入费用待核 |
| 账单与授权。费用、租户管理员 | P2 已知 600 输入、240 输出，输入每千 ¥0.010、输出每千 ¥0.030，估算 ¥0.0132。使用同币种、模型与报价期 | 主模型未回执及报价失效留待核。另一空间的值班人查不到该运行及日志正文 |

这三行是原创构拟演练，政策天数与费率均为模拟。业务断言包括发布前后两个版本、渠道局部成功、答案引用 V2、供应商超时和费用未知、回执去重以及跨空间未授权。详情中的比较表、原创回执图及两个工作台原型围绕同一练习。运营可从待核定位原回执，产品可说明按钮的权限和状态，研发可用精确 CHECK 回放。

[知识批次](../../../../knowledge-data/ai-application-platform-release-operations/README.md) · [模块研究包](../../../../knowledge-data/packages/module.ai-application-platform-release-operations.json) · [原创回执图](../../../../knowledge-data/illustrations/ai-app-publish-run-receipts-v1.png)


### LangChain4j 实际库回调走查

本机 JDK 21 载入 LangChain4j core 1.13.1。用 `ChatModel.chat(..)` 驱动实际库回调，本地 `doChat` 样例模拟主模型异常及备用模型正常响应，两次尝试挂各自的 `ChatModelListener`。回读顺序为 P1 请求、P1 本地异常、P2 请求、P2 响应。响应可读取 600 输入 Token 与 240 输出 Token，一次业务回答在调用方记为成功，已知估算复算 ¥0.0132。此次演练验证同步 API 的本地回调和可观察结果，供应商终态及费用凭证仍保留待核。

另准备了 n8n 2.0.0 独立容器的 Webhook 版本走查。本机未拿到完整镜像，注册表匿名查询返回 HTTP 429，因而保留为未运行。n8n 的发布语义来自公开操作文档和固定提交代码。

## 保留的研究问题

- 真实用户渠道及产品登录态尚未对照。商业 Coze 的工作流依赖版本、商店审核与地区可用性仅保留待核线索。FastGPT 与 Dify 云套餐的保留时间和导出字段仍需按真实环境确认。
- 当前完成公开资料和选定代码的 E1 核对、构拟案例与候选方案。供应商结算、跨租户治理、付费模式、模型限流和真实用户成效仍需授权记录、独立领域复核和运行样本。
- 应用发布 D2 之外，模型服务、知识工程、评估、商业化与治理的深度任务分别从共享模型配额、局部索引失败、精确评测分母、迟到费用和敏感正文授权开始。保留原样的可解释工作流规则，明确应用平台产品层、编排框架和模型供应方各自的责任。
