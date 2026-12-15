# BizAtlas 建设路线

P1.5 已复测逐结论修订和独立批准。下一阶段优先诊断来源主体和结论适用范围，核对原依据不足的结论，并在获准独立资源上检查实际检索、推理服务与个案凭证。 [P1.5 局部修订复核](docs/delivery/bizatlas-v2/P15_REVIEW.md)

P1.4 完成条件推理及新题人工定证。继续分离规则和个案确认，复核时保护数量和时序，待独立资源与模型授权就绪后用新题实测召回、答案及权限。 [P1.4 业务条件核验](docs/delivery/bizatlas-v2/P14_CONDITIONS.md)

P1.3 已隔离评估证据充分度和独立盲答。下一步在独立实例以冻结同卡输入完成 8B、14B 和可获准的更大模型对照，验证例外条件、引用支撑、实单缺证和调用预算，随后用新封存题及真实 HTTP 复审。 [P1.3 同卡实验](docs/delivery/bizatlas-v2/P13_ORACLE.md)

P1 第二阶段已核对真实模型与证据选择。下一步在独立资源上补全服务重测，拆分规则咨询与个案事实核验，补齐可引用的正向业务依据。冻结实现后独立复核新盲测，开发和独立完整率均须达到 60%，并通过引用、拒答及权限门槛。 [P1 第二阶段](docs/delivery/bizatlas-v2/P1_EXPERIMENTS.md)

P1 已完成 R83 词法组合与助手同题对照。下一步固定候选集，分别评测补证和选句，通过独立题与权限回归后再决定启用。 [P1 同题诊断](docs/delivery/bizatlas-v2/AI_SPECIALTY.md#p1-同题检索与答点诊断)

P0 先复验首日内存与隔离长时对照，按批准窗口迁移执行器及视图，再跨版本验证自然回执。AI 下一阶段以入库、召回和证据完整性为重点。 [调度验收](docs/delivery/bizatlas-v2/SCHEDULER_P0.md)

R83 性能专项完成两档固定预算对照，按现有布局推进长时混合容量。类型前置和精确引用优化已验证。搜索的开头词项覆盖候选轻微提升开发前四召回，默认关闭。搜索仍需补独立业务质量，完整拓扑满足资源预检后再跑业务写入、撤回和消息对账。 [类型与预算对照](docs/delivery/bizatlas-v2/PERFORMANCE_PLAN.md#第八批--类型前置与精确引用) · [开头词项对照](docs/delivery/bizatlas-v2/SEARCH_VERIFICATION.md#r83-开头词项覆盖对照)

[项目演进路线](docs/11-项目演进路线.md#阶段与交付) 是阶段状态、目标、交付物和验收依据的维护入口。阶段完成或顺序调整时，更新该表，再从本页确认文件可达。

| 需要查看的内容 | 对应文档 |
| --- | --- |
| 整体路线及阶段状态 | [阶段与交付](docs/11-项目演进路线.md#阶段与交付) |
| Java 后端工程 | [模块、规范与实际验证](docs/technical-design/08-Java工程规范与重构.md) |
| V2.0 分布式架构 | [数据权威与服务边界](docs/delivery/bizatlas-v2/ARCHITECTURE.md) · [四批收尾](docs/delivery/bizatlas-v2/MIGRATION_PLAN.md#业务迁移四批收尾) · [产品闭环与四类进度](docs/delivery/bizatlas-v2/PROGRESS_STATE.md#四类进度与本批任务) · [知识管理首条浏览器链路](docs/delivery/bizatlas-v2/LOCAL_RUNTIME.md#浏览器知识管理) · [知识使用端收尾](docs/delivery/bizatlas-v2/LOCAL_RUNTIME.md#知识使用端收尾验收) · [技术总账](docs/delivery/bizatlas-v2/TECH_STACK.md) · [业务迁移统计](docs/delivery/bizatlas-v2/PROGRESS_STATE.md#产品业务迁移统计) · [正式切换门禁](docs/delivery/bizatlas-v2/PROGRESS_STATE.md#正式切换门禁统计) |
| V2 AI 记忆与上下文 | [个人和项目、团队分享、参考任务及部署条件](docs/delivery/bizatlas-v2/AI_MEMORY.md#记忆与业务能力闭环) |
| R83 发布与应付 | [发布核验与发票余量](docs/delivery/bizatlas-v2/AI_SPECIALTY.md#r83-发布核验与发票余量)。后续核实 D27 凭证禁令与 D32 逐行责任人，补证前保留原分。 |
| R83 排程与数量边界 | [排程零容量与题设边界](docs/delivery/bizatlas-v2/AI_SPECIALTY.md#r83-排程零容量与题设边界)。后续先查制造成本来源凭证的授权依据和采购逐行责任人，缺证继续留空。 |
| R83 条件试算 | [题设试算与交接取证](docs/delivery/bizatlas-v2/AI_SPECIALTY.md#r83-题设试算与交接取证)。下一步在独立样本检查改写问法与歧义输入，实际业务回执、外发和发布各自核验。 |
| R83 本机答案适用性 | [数量与处置条件](docs/delivery/bizatlas-v2/AI_SPECIALTY.md#r83-数量与处置条件复核)。下一步按可用原句和回执核对漏项，正式启用及新外发仍各自待批。 |
| R83 正式运行与本机候选 | [原卷恢复与应用制品](docs/delivery/bizatlas-v2/PROGRESS_STATE.md#r83-正式恢复和两批上线) · [检索实测](docs/delivery/bizatlas-v2/SEARCH_VERIFICATION.md#r83-正式入口同题复测) · [助手候选](docs/delivery/bizatlas-v2/AI_SPECIALTY.md#r83-本机答案与-aps-续建候选) |
| R83 搜索与 AI 质量攻坚 | [词法对照与独立工程题](docs/delivery/bizatlas-v2/SEARCH_VERIFICATION.md#r83-中文问句和业务答案攻坚) · [真实向量小批](docs/delivery/bizatlas-v2/SEARCH_VERIFICATION.md#r83-真实向量小批对照) · [真实模型与 APS](docs/delivery/bizatlas-v2/AI_SPECIALTY.md#r83-真实模型与-aps-回执) · [授权与账本](docs/delivery/bizatlas-v2/MODEL_AUTHORIZATION.md#r83-实际调用回执) |
| V2 AI 实际使用 | [开发预览和分批候选](docs/delivery/bizatlas-v2/AI_MEMORY.md#实际使用与分批发布候选) · [答案集中优化](docs/delivery/bizatlas-v2/AI_SPECIALTY.md#r81-实际使用与业务答案集中优化) |
| V2 AI 质量续批 | [业务质量与工具编排](docs/delivery/bizatlas-v2/AI_SPECIALTY.md#r81-业务任务验收与工具编排) · [R81 全库语义与可信答案](docs/delivery/bizatlas-v2/AI_SPECIALTY.md#r81-全库语义和可信答案) · [首轮 OpenAI 实测](docs/delivery/bizatlas-v2/AI_SPECIALTY.md#首轮-openai-验证) |
| 当前多领域建设 | [五条建设主线](docs/11-项目演进路线.md#v2-日常运行后的五条建设主线) · [R83 探索发行](docs/delivery/bizatlas-v2/KNOWLEDGE_R83.md) · [领域任务池](docs/delivery/bizatlas-v1/DELIVERY_PLAN.md#全领域知识扩展) |
| 最近交付 | [结构化业务分析 · R80](docs/delivery/bizatlas-v1/business-acceptance/README.md#r80-确定性业务分析复验) · [ITSM 履约与存量复核 · R79](docs/delivery/bizatlas-v1/DELIVERY_STATUS.md#r79-itsm-履约与存量批量复核) · [APS 有限排程 · R78](docs/delivery/bizatlas-v1/DELIVERY_STATUS.md#r78-aps-有限排程与改排回执) · [生产质量放行与仓库回执 · R77](docs/delivery/bizatlas-v1/DELIVERY_STATUS.md#r77-生产质量放行与仓库回执) · [旅游住宿 · R76](docs/delivery/bizatlas-v1/DELIVERY_STATUS.md#r76-旅游住宿与存量复核) · [AI 业务答案独立复验](docs/delivery/bizatlas-v1/business-acceptance/README.md#r75-后业务答案专项) |
| V1.0 建设任务池 · 第二阶段 | [优先级、依赖与验收](docs/delivery/bizatlas-v1/DELIVERY_PLAN.md) · [运行盘点与实施状态](docs/delivery/bizatlas-v1/DELIVERY_STATUS.md) |
| R67 后的并行建设 | [领域扩展、存量质量、AI 与多媒体](docs/delivery/bizatlas-v1/DELIVERY_PLAN.md#r67-后的并行建设) |
| 全领域扩展 | [六阶段路线与领域任务池](docs/delivery/bizatlas-v1/DELIVERY_PLAN.md#全领域知识扩展) · [首批回执](docs/delivery/bizatlas-v1/DELIVERY_STATUS.md#全领域扩展首批) |
| 企业经营链路 | [六条链路与后续建设](docs/delivery/bizatlas-v1/DELIVERY_PLAN.md#企业经营的六条端到端链路) · [P2M、SaaS、月结和会签 R37–39](docs/delivery/bizatlas-v1/DELIVERY_STATUS.md#p2msaas-与接续链路) · [订单到收款 R35/R36](docs/delivery/bizatlas-v1/DELIVERY_STATUS.md#订单到收款与审批协同) · [仓储运输 R33/R34](docs/delivery/bizatlas-v1/DELIVERY_STATUS.md#企业经营链路与仓运交付) |
| 多来源业务研究 | [来源覆盖、优惠券试点与应用范围](docs/delivery/bizatlas-v1/source-research/README.md) |
| 当前并行推进 | [MVP 0.2 与 AI 闭环深化](docs/technical-design/07-部署测试与实施.md#mvp-02-与-ai-闭环深化) · [全领域业务知识](KNOWLEDGE_PROGRESS.md) |
| 最新内容与下一批 | [履约与导入恢复](KNOWLEDGE_PROGRESS.md#探索发行-27-的履约与导入恢复) · [优惠券投放与预算](KNOWLEDGE_PROGRESS.md#探索发行-23-的-优惠券投放与预算) · [跨系统链路](KNOWLEDGE_PROGRESS.md#跨系统链路) |
| 产品体验 | [全站探索、设计中心与真实使用验收](docs/product-design/全站体验验收.md) |
| 产品设计与复用 | [系统研究包导出](docs/technical-design/07-部署测试与实施.md#系统研究包试点) · [MVP 0.3 知识复用设计](docs/technical-design/07-部署测试与实施.md#mvp-实施交接) |
| 工程 MVP 的用户任务及验收 | [MVP 0.1–0.3](docs/10-MVP建设方案.md#工程交付顺序) · [验收建议](docs/10-MVP建设方案.md#mvp-验收建议) |
| 内容线的专题、建库计划与复核 | [分批交付与产能](docs/15-知识生产与首批内容计划.md#分批交付与产能估算) |
| 当前执行位置与恢复 | [CODEX_PROGRESS.md](CODEX_PROGRESS.md) |
| V2 正式切换和切换后建设 | [已完成正式切换](docs/delivery/bizatlas-v2/TECH_ACCEPTANCE.md#正式切换实测) · [必要门禁](docs/delivery/bizatlas-v2/PROGRESS_STATE.md#正式切换门禁统计) · [切换及回退](docs/delivery/bizatlas-v2/MIGRATION_PLAN.md#切流预演与回退顺序) |
| V2 剩余工程及独立验收 | [本轮回执](docs/delivery/bizatlas-v2/TECH_ACCEPTANCE.md#本地目标验收与签收) · [业务方操作清单](docs/delivery/bizatlas-v2/PROGRESS_STATE.md#独立验收的业务方操作清单) · [本机验收与资源](docs/delivery/bizatlas-v2/CAPACITY_VERIFICATION.md#本地目标环境与容量验收) · [企业部署扩展](docs/delivery/bizatlas-v2/CAPACITY_VERIFICATION.md#独立-linux-集中验收) |
