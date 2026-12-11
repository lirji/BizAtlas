# R83 项目计划与交付、搜索零结果分诊候选

本批面向项目经理、工作包负责人、具名签认人及搜索运营。R83 按 R82 原生审核回执固定依赖。两组交换批次均为修订 2，沿 R83 词表组装。 [项目依赖与签认](../project-milestone-dependencies/README.md) · [搜索分诊](../discovery-zero-result-triage/README.md) · [R83 运行验收与正式回执](../../../docs/delivery/bizatlas-v2/KNOWLEDGE_R83.md)

## 装配验证

| 项目 | 结果 |
| --- | --- |
| R82 基线 | 从仓库重建的 SHA-256 为 `d5029cd1090e4cbfdd8d8deddb8c2fa9375821a49935cc99a9d3d4a55a8c0da3`，与 R82 已审核候选回执一致。 |
| R83 原生候选 | SHA-256 为 `2a678fec7dd50d6496d20db189b1701d5d9f254396b071000fdddc6c9d58af3c`，2,673,868 字节，共 2,407 张有效卡、2,790 条有效关系及 507 项来源。 |
| 本批净增 | 23 张卡、40 条关系、9 项来源、2 个研究包版本、2 份新菜单、1 份菜单增版和 3 份原型。全部 R82 卡片、关系和来源保留精确版本。32 个原图关联随 R83 发行号继承，复用原资产与摘要。 |
| 重新编排 | 项目知识编入 OA 的独立项目计划与交付领域。搜索模块复用原查询回放、可见性、索引追平及零结果率，沿原菜单与包标识使用 `menu.query.diagnostics@2`、`pkg.module.search-operations@2`。 |
| 构拟复验 | P17 的三组最早签认日为 2026-12-14、15、16，B 锁在 12-14 时发生冲突。S-27 的样本条件对照得到 0→2→0，分别为原筛选、移除可调筛选和撤权后可见数。 |
| 运行前门槛 | 核对日常探索头与 R82 正式装配结果，再用当前 Authority 候选预检和隔离发行核验。复验 Java/MySQL、浏览器桌面与窄屏、包及 MCP 回读、精确历史、授权和撤回。真实组织权限、材料回执和搜索生产数据继续待获授权核验。 |

候选工具先按原生编码复核冻结 R82 摘要，再在临时目录复用历史输入和同一原生准备程序。R83 生产前可停在本地静态校验。生成 JSON 时显式指定新文件。

~~~sh
uv run --offline --no-project --with 'jsonschema>=4.22,<5' python knowledge-data/drafts/r83-candidate/prepare.py
~~~

本机回执在 `.runtime/bizatlas-v2/product-next/r83-assembly-v2/`。其中 `candidate.json` 为摘要和差量统计，`scenarios.log` 对照菜单、原图及构拟算例。构拟走查只检验设计输入和预期，运行结果待实测。

## 精确卡片编辑走查

| 卡片 | 已对照的业务操作或判定 |
| --- | --- |
| `cap.project.delivery-dependencies@1` | 核对里程碑计划、预测、资料与实际签认的查询边界，项目、OA 和 ITSM 各自持有权威事实。 |
| `cap.project.delivery-dependencies.schedule@1` | 从上游变更找到下游影响行，按同一计划和日历预览冲突。 |
| `cap.project.delivery-dependencies.accept@1` | 签认回执依清单和当前材料，补验、退回及原决定可回查。 |
| `scn.project.predecessor-delay@1` | 构拟 P17 复算延期影响，保留承诺日和锁定冲突。 |
| `scn.project.milestone-evidence-gap@1` | 负责人补交当前材料，签认人核对同一本清单与原回执。 |
| `fn.project.preview-and-apply-reschedule@1` | 在原影响集上重查日历、修订与权限，必需行有冲突时拒绝整组。 |
| `fn.project.sign-milestone-with-evidence@1` | 重试按原动作查询，材料失效后核对当前状态并留新决定。 |
| `rule.project.fs-link-eligibility@1` | 对照同项目两端授权、重复边及成环拒绝。 |
| `rule.project.fs-workday-forecast@1` | 合流取最后有效前置完成日，工作日历决定下一可行日，保留原计划的有效缓冲。 |
| `rule.project.milestone-actual-signoff@1` | 缺件或来源待核时保留待核及到期未达，签认可追到人员与版本。 |
| `ux.project.reschedule-impact-review@1` | 岗位原型对应当期计划、日历、锁定冲突和改期动作号。 |
| `ux.project.milestone-evidence-review@1` | 原型分开补交、签认、退回与原动作回查的权限与反馈。 |
| `flow.project.dependency-to-signoff@1` | 上游延误、改期、具名签认和补验回路对应参考流程图。 |
| `model.project.plan-and-signoff@1` | 计划修订、日历、关系、外部回执、实际签认和补验证据各有标识。 |
| `metric.project.forecast-late-milestones@1` | 同窗口有效预测进入分母，晚于承诺进入分子，未知另记。 |
| `access.project.schedule-and-milestone-duty@1` | 两端读取和管理、材料上传、具名签认和重复回执分别核权。 |
| `check.project.p17-schedule-and-signoff@1` | 固定年份、时区、可复算输入和并发、失权、缺件的可观察结果。 |
| `case.project.dependency-product-comparison@1` | 逐条核对飞书项目两份说明、Asana 帮助和 OpenProject 固定提交的两处实现。 |
| `flow.search.empty-result-triage@1` | 定位原请求，查目录与读取证据，再分派并关联同范围回执。 |
| `rule.search.empty-result-classification@1` | 区分正常零命中及过期、降级、故障、拒绝和分页。保留历史原因的证据不足。 |
| `ux.search.empty-result-triage@1` | 菜单和原型由原诊断入口延伸到脱敏回放、条件对照、收单和复验。 |
| `case.search.empty-result-platform-boundaries@1` | 逐条核对 Algolia 两份支持资料、OpenSearch 行业算法版及 Shopify 主题搜索。 |
| `check.search.empty-result-triage@1` | 构拟 S-27 规定当前授权、强制可见条件、响应类及尝试和归档的回执语义。 |

2026-12-10 实读 9 项已登记公开来源及 OpenProject 固定提交的许可。9 条 E1 陈述限两张平台实践案例，定位沿原卡的陈述编号与来源引用。其他 21 张为构拟设计 E0。本轮采用释义和原文链接。领域签收需由具备适用职责的人员另行确认。 [项目来源与权利范围](../../../docs/delivery/bizatlas-v1/source-research/project-milestone-dependencies.md) · [搜索来源与权利范围](../../../docs/delivery/bizatlas-v1/source-research/discovery-zero-result-triage.md)
