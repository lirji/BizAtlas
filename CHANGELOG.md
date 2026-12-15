# BizAtlas 版本变更

2026-12-15 · 新增 claim_repair.py、对应测试和 P15_REVIEW.md，复用 grounded_reasoning.py 回环传输。更新技术总账、验收和恢复入口。 [P1.5 局部修订复核](docs/delivery/bizatlas-v2/P15_REVIEW.md)

2026-12-15 · 修正 Assistant 数量及直接状态询问，增加工具路径回归、四张知识草稿、独立题回放及原句夹具验证。新增 P14_CONDITIONS、P14_FRESH，同步技术与内容台账。 [P1.4 业务条件核验](docs/delivery/bizatlas-v2/P14_CONDITIONS.md)

2026-12-15 · P1.3 新增 oracle_context、compare_title_selection、grounded_reasoning 和定向测试，修改本地生成回执的模型身份检查。新增 P13_ORACLE、P13_KNOWLEDGE、P13_INDEPENDENT，补充技术登记与验收。 [P1.3 同卡实验](docs/delivery/bizatlas-v2/P13_ORACLE.md)

2026-12-15 · Assistant 新增同主题补卡和连续规则选句开关、定向用例、隔离检索与本机模型回放工具。新增 P1_EXPERIMENTS、P1_CASES、P1_MODEL_TRACE、P1_SEALED，更新技术总账、专项验收、架构、目录及进度。候选未启用。 [P1 第二阶段](docs/delivery/bizatlas-v2/P1_EXPERIMENTS.md)

2026-12-15 · evaluate-ai-development.py 和对应单测增加逐引用、答点、截断及同题差异诊断。同步 AI 专项、技术总账、验收、进度和路线。 [P1 同题诊断](docs/delivery/bizatlas-v2/AI_SPECIALTY.md#p1-同题检索与答点诊断)

2026-12-15 · 新增有效发行对账视图、V005、幂等复核、内存实验、停机审计与定时观察器。调整正式 Compose 探针、调度启停预检、回归及 CLI 错误登记，同步 README、运行手册和专项报告。未部署候选。 [调度验收](docs/delivery/bizatlas-v2/SCHEDULER_P0.md)

2026-12-15 · R83 搜索类型前置、精确引用及开头词项覆盖。修改 Authority 分面查询和 Search 引用验证，新增独立默认关闭的排序配置及 Java 回归。登记固定缓存预算、真实索引、分面和契约核对，同步性能、搜索和 V2 技术与进度台账。 [性能](docs/delivery/bizatlas-v2/PERFORMANCE_PLAN.md#第八批--类型前置与精确引用) · [排序](docs/delivery/bizatlas-v2/SEARCH_VERIFICATION.md#r83-开头词项覆盖对照)

2026-12-15 · R83 分面缓存与搜索质量。调整 Authority 分面冷载求交、聚合与准入观测，增加 Search 重点词评分去重及默认关闭的配置，覆盖相关 Java 回归。同步性能计划、搜索验证、技术台账与交付状态。 [分面冷载](docs/delivery/bizatlas-v2/PERFORMANCE_PLAN.md#第七批--分面冷载与缓存准入) · [重点词对照](docs/delivery/bizatlas-v2/SEARCH_VERIFICATION.md#r83-重点词去重对照)

2026-12-13 · R83 性能第六批。新增混合负载回执复算脚本及回归，补充容量实测、增长样本边界与缓存取舍，同步 V2 技术台账。 [第六批分组实测](docs/delivery/bizatlas-v2/CAPACITY_VERIFICATION.md#r83-第六批分组容量实测)

2026-12-13 · R83 性能第五批。修改 PublishedKnowledgeSearch、ReadSearchFacets 与对应回归，更新性能计划、搜索验证、架构及技术台账。 [第五批验证](docs/delivery/bizatlas-v2/PERFORMANCE_PLAN.md#第五批--宽词成员核验与选集复用)

2026-12-13 · R83 性能第四批。Assistant 复用本机连接、限制项目正文读取时间，增加图谱尝试次数及耗时指标。Authority 合并问答正文查询。同步性能计划、搜索与 AI 验证和 V2 技术台账。 [第四批验证](docs/delivery/bizatlas-v2/PERFORMANCE_PLAN.md#第四批--助手取证与宽词分段)

2026-12-13 · R83 性能第三批。新增 Catalog 在线读退避、单探针恢复、绕过计量与断连回归。同步[性能计划](docs/delivery/bizatlas-v2/PERFORMANCE_PLAN.md)、[Gateway 参数实验](docs/delivery/bizatlas-v2/R83_GATEWAY_EXPERIMENT.md)和 V2 技术台账。

2026-12-13 · R83 性能第二批。地图及 OpenAPI 新增策略修订，显式发行搜索并行加载，隔离预读查询键。新增 Authority、浏览器回归与[资源基线](docs/delivery/bizatlas-v2/R83_RESOURCE_BASELINE.md)，同步[性能专项](docs/delivery/bizatlas-v2/PERFORMANCE_PLAN.md)及 V2 台账。

2026-12-13 · R83 性能首批。新增专项计划、Catalog 授权与缓存计时及配置、Authority 分面续页复用和回归测试。同步设计索引、演进路线与 V2 技术台账。 [改造计划及证据](docs/delivery/bizatlas-v2/PERFORMANCE_PLAN.md)

按版本登记可查阅的设计差异和阶段交付。每项的具体变更、验证口径和文档清单保存在相应版本记录中。

| 版本 | 变更入口 |
| --- | --- |
| V2.0 R83 发布与应付 | [发布核验与发票余量](docs/delivery/bizatlas-v2/AI_SPECIALTY.md#r83-发布核验与发票余量)。更新 Assistant 发布规则选择、区域示例过滤、发票余量试算和原句排序，以及历史页、契约及回归。 |
| V2.0 R83 试算输入 | [排程零容量与题设边界](docs/delivery/bizatlas-v2/AI_SPECIALTY.md#r83-排程零容量与题设边界)。更新 Assistant 原始数值校验、排程复核提示、活动与返工句式、权限与回放测试及契约。 |
| V2.0 R83 条件试算 | [题设试算与交接取证](docs/delivery/bizatlas-v2/AI_SPECIALTY.md#r83-题设试算与交接取证)。Assistant 新增同卡依据复核、历史重算和流程卡选择，Web 展示计算步骤、待确认条件与来源。 |
| V2.0 R83 本机答案适用性 | [算例过滤、同卡后续处置与分组金额校验](docs/delivery/bizatlas-v2/AI_SPECIALTY.md#r83-数量与处置条件复核) |
| V2.0 R83 正式恢复与分批上线 | [原卷恢复与应用制品](docs/delivery/bizatlas-v2/PROGRESS_STATE.md#r83-正式恢复和两批上线) · [检索实测](docs/delivery/bizatlas-v2/SEARCH_VERIFICATION.md#r83-正式入口同题复测) · [助手候选](docs/delivery/bizatlas-v2/AI_SPECIALTY.md#r83-本机答案与-aps-续建候选) |
| V2.0 R83 检索与业务答案攻坚 | [中文问句及工程盲测](docs/delivery/bizatlas-v2/SEARCH_VERIFICATION.md#r83-中文问句和业务答案攻坚) · [真实向量小批](docs/delivery/bizatlas-v2/SEARCH_VERIFICATION.md#r83-真实向量小批对照) · [真实模型与 APS](docs/delivery/bizatlas-v2/AI_SPECIALTY.md#r83-真实模型与-aps-回执) · [调用及账本](docs/delivery/bizatlas-v2/MODEL_AUTHORIZATION.md#r83-实际调用回执) |
| V2.0 R83 搜索与助手候选 | [检索与评测](docs/delivery/bizatlas-v2/SEARCH_VERIFICATION.md#r83-搜索实用化候选) · [用精确知识继续问答](docs/delivery/bizatlas-v2/AI_SPECIALTY.md#r83-搜索交接与本机业务答案) |
| V2.0 R83 探索批次 | [项目依赖、搜索零结果分诊及正式批次回执](docs/delivery/bizatlas-v2/KNOWLEDGE_R83.md) |
| V2.0 探索批次个人与企业审核 | [审核与发行契约](docs/delivery/bizatlas-v2/CONTRACTS.md#企业与个人批次审核模式) · [R82 批次 1 续作](docs/delivery/bizatlas-v2/KNOWLEDGE_R82.md#个人建设模式续作) · [定向运行验收](docs/delivery/bizatlas-v2/TECH_ACCEPTANCE.md#探索批次审核模式) |
| V2.0 AI 实际使用与答案集中优化 | [登录、正式制品和分批发布候选](docs/delivery/bizatlas-v2/AI_MEMORY.md#实际使用与分批发布候选) · [R81 逐题复评与模型对照](docs/delivery/bizatlas-v2/AI_SPECIALTY.md#r81-实际使用与业务答案集中优化) · [APS 回执与工具诊断](docs/delivery/bizatlas-v2/AI_SPECIALTY.md#aps-真实模型与本地工具复验) |
| V2.0 AI 记忆与业务能力闭环 | [个人与团队记忆和参考任务](docs/delivery/bizatlas-v2/AI_MEMORY.md#记忆与业务能力闭环) · [APS 回环、D12 及质量复评](docs/delivery/bizatlas-v2/AI_SPECIALTY.md#记忆与业务能力闭环评测) |
| V2.0 界面升级 · 第四阶段工作台 | [工作台与集中回归](docs/design-system/检查与验收.md#v2-工作台验收) |
| V2.0 界面升级 · 第三阶段核心探索 | [8 个入口与浏览器证据](docs/design-system/检查与验收.md#v2-核心探索验收) |
| V2.0 界面升级 · 第二阶段知识阅读 | [12 类展示与证据](docs/design-system/检查与验收.md#v2-知识阅读验收) |
| V2.0 界面升级 · 第一阶段样板 | [视觉规范](docs/design-system/视觉与组件规范.md#v2-蓝白视觉样板) · [运行与浏览器回执](docs/design-system/检查与验收.md#v2-视觉样板预览) |
| V2.0 R81 OpenAI 首轮验证 | [隔离调用、费用预占和同范围检索](docs/delivery/bizatlas-v2/AI_SPECIALTY.md#首轮-openai-验证) |
| V2.0 会话记忆与上下文 | [阶段计划、世代校验与隔离验证](docs/delivery/bizatlas-v2/AI_MEMORY.md) |
| V2.0 R81 业务答案与工具编排 | [逐题复评、模型对照及工具证据](docs/delivery/bizatlas-v2/AI_SPECIALTY.md#r81-业务任务验收与工具编排) |
| V2.0 R81 全库语义和可信答案 | [分片审批、真实索引对照与可信答案验收](docs/delivery/bizatlas-v2/AI_SPECIALTY.md#r81-全库语义和可信答案) |
| V2.0 R81 AI 质量续批 | [归一化排序、缺证、答点定位及用量](docs/delivery/bizatlas-v2/AI_SPECIALTY.md#r81-实际模型与检索质量续批) |
| V2.0 R82 知识候选 | [景区票务、考勤更正、分行售后及运行验收](docs/delivery/bizatlas-v2/KNOWLEDGE_R82.md) |
| V2.0 本机正式切换 | [正式迁移与运行回执](docs/delivery/bizatlas-v2/TECH_ACCEPTANCE.md#正式切换实测) · [写后原生恢复](docs/delivery/bizatlas-v2/WRITE_RECOVERY.md) |
| V2.0 正式切换预检 | [必要门禁与后续建设](docs/delivery/bizatlas-v2/PROGRESS_STATE.md#正式切换门禁统计) · [V1 备份恢复及 V2 回验](docs/delivery/bizatlas-v2/TECH_ACCEPTANCE.md#正式切换预检) · [回退顺序](docs/delivery/bizatlas-v2/MIGRATION_PLAN.md#回退条件) |
| V2.0 验收阻断解除与技术集中收尾 | [技术验收与证据](docs/delivery/bizatlas-v2/TECH_ACCEPTANCE.md#验收阻断解除与技术集中收尾) · [Linux 预演](docs/delivery/bizatlas-v2/CAPACITY_VERIFICATION.md#独立-linux-集中验收) |
| V2.0 多 Agent 持续验收 | [六条专线与原始回执](docs/delivery/bizatlas-v2/TECH_ACCEPTANCE.md#多-agent-持续验收) · [Nacos Config L5](docs/delivery/bizatlas-v2/TECH_ACCEPTANCE.md#nacos-config-实时配置验收) · [角色与外部签收](docs/delivery/bizatlas-v2/PROGRESS_STATE.md#四类进度与本批任务) |
| V2.0 本机目标及验收基线 | [环境与容量](docs/delivery/bizatlas-v2/CAPACITY_VERIFICATION.md#本地目标环境与容量验收) · [40 项技术重排](docs/delivery/bizatlas-v2/TECH_STACK.md#剩余技术验收分类) · [本机实测](docs/delivery/bizatlas-v2/TECH_ACCEPTANCE.md#本地目标验收与签收) · [正式切换门禁](docs/delivery/bizatlas-v2/PROGRESS_STATE.md#正式切换门禁统计) |
| V2.0 六条专线集中验收 | [工程集成与真实回执](docs/delivery/bizatlas-v2/TECH_ACCEPTANCE.md#六条专线集中验收) · [独立评测](docs/delivery/bizatlas-v2/INDEPENDENT_EVALUATION.md#逐题复核入口) · [资源预检](docs/delivery/bizatlas-v2/CAPACITY_VERIFICATION.md#全拓扑采样与两小时混合窗口) |
| V2.0 工程验收集中收尾 | [OpenAPI 与真实网关回执](docs/delivery/bizatlas-v2/TECH_ACCEPTANCE.md#工程验收集中收尾) · [四维迁移矩阵](docs/delivery/bizatlas-v2/PROGRESS_STATE.md#产品业务迁移统计) · [具名 E2 复核入口](docs/delivery/bizatlas-v2/E2_REVIEW_CANDIDATES.md) |
| V2.0 独立验收准备与资源预演 | [角色、出箱和投影](docs/delivery/bizatlas-v2/TECH_ACCEPTANCE.md#独立验收准备批次) · [E2 候选与独立评审](docs/delivery/bizatlas-v2/PROGRESS_STATE.md#独立验收的业务方操作清单) · [资源预算](docs/delivery/bizatlas-v2/CAPACITY_VERIFICATION.md#32-gib-本机资源预算与预演) |
| V2.0 结构化搜索候选与助手规划、复算 | [搜索](docs/delivery/bizatlas-v2/SEARCH_VERIFICATION.md#冻结系统与研究包候选) · [助手](docs/delivery/bizatlas-v2/ASSISTANT_VERIFICATION.md#规划与复算进入对话) · [验收](docs/delivery/bizatlas-v2/TECH_ACCEPTANCE.md#剩余工程集中验收) |
| V2.0 团队治理、授权搜索与关系问答 | [业务矩阵](docs/delivery/bizatlas-v2/PROGRESS_STATE.md#四类进度与本批任务) · [团队与正式治理契约](docs/delivery/bizatlas-v2/CONTRACTS.md#团队探索审核与发行) · [技术验收](docs/delivery/bizatlas-v2/TECH_ACCEPTANCE.md#产品闭环续批验证) |
| V2.0 分域工作台、正式编排及检索质量 | [工作台](docs/delivery/bizatlas-v2/LOCAL_RUNTIME.md#组织账号与-production-授权) · [正式编排](docs/delivery/bizatlas-v2/LOCAL_RUNTIME.md#正式关系与集合联合复核) · [分面检索](docs/delivery/bizatlas-v2/SEARCH_VERIFICATION.md#分面回执瘦身与词项覆盖试验) · [助手降级](docs/delivery/bizatlas-v2/ASSISTANT_VERIFICATION.md#多工具故障降级) |
| V2.0 参考空间治理职责、在线撤回和多工具 | [角色与工作台](docs/delivery/bizatlas-v2/LOCAL_RUNTIME.md#组织账号与-production-授权) · [撤回和投影](docs/delivery/bizatlas-v2/RECONCILIATION_VERIFICATION.md#正式联合发行撤回的跨投影回执) · [工具](docs/delivery/bizatlas-v2/ASSISTANT_VERIFICATION.md#模型工具调用) |
| V2.0 团队账号与角色管理 | [团队角色分页、建档、授撤及实时编辑权](docs/delivery/bizatlas-v2/LOCAL_RUNTIME.md#组织账号与-production-授权) |
| V2.0 正式联合发行 | [精确关系、集合、多人复核及事务回滚](docs/delivery/bizatlas-v2/LOCAL_RUNTIME.md#正式关系与集合联合复核) |
| V2.0 搜索及助手验收 | [百炼维度隔离与专业重排](docs/delivery/bizatlas-v2/SEARCH_VERIFICATION.md#百炼构拟目录版本隔离) · [DeepSeek 用量及资源](docs/delivery/bizatlas-v2/ASSISTANT_VERIFICATION.md#构拟业务题与资源采样) |
| V2.0 DeepSeek、百炼向量与并行业务收尾 | [模型统一](docs/delivery/bizatlas-v2/ASSISTANT_VERIFICATION.md#deepseek-统一运行与候选草稿) · [私人规划知识包](docs/delivery/bizatlas-v2/LOCAL_RUNTIME.md#私人规划知识包) · [Flyway 验收](docs/delivery/bizatlas-v2/TECH_ACCEPTANCE.md#flyway-逐库迁移与回读) |
| V2.0 剩余业务收尾批次 | [正式卡片复核与发行](docs/delivery/bizatlas-v2/LOCAL_RUNTIME.md#正式卡片复核发行与撤回) · [个人及团队规划](docs/delivery/bizatlas-v2/LOCAL_RUNTIME.md#个人与团队固定发行及实时规划授权) · [搜索在线验收](docs/delivery/bizatlas-v2/SEARCH_VERIFICATION.md#浏览器搜索在线质量与尾延迟) · [助手验收](docs/delivery/bizatlas-v2/ASSISTANT_VERIFICATION.md) |
| V2.0 助手来源转知识生产 | [精确会话、当前许可、任务和待核草稿](docs/delivery/bizatlas-v2/LOCAL_RUNTIME.md#浏览器本机起草) |
| V2.0 首页、全局搜索及术语 | [专题、发行续页、术语别名和精确跳转](docs/delivery/bizatlas-v2/LOCAL_RUNTIME.md#浏览器首页全局搜索与术语) |
| V2.0 助手浏览器生成与停止 | [流式进度、所有人停止及持久化回放](docs/delivery/bizatlas-v2/ASSISTANT_VERIFICATION.md#v2-浏览器生成与停止) |
| V2.0 工作台本机 AI 起草 | [许可输入、E0 待核、人工送审及回滚](docs/delivery/bizatlas-v2/LOCAL_RUNTIME.md#浏览器本机起草) |
| V2.0 账号与参考空间权限 | [账号目录、读者授撤和资源权限复验](docs/delivery/bizatlas-v2/LOCAL_RUNTIME.md#浏览器账号与参考空间权限) |
| V2.0 建设工作台迁移 | [任务与批次、精确草稿、发行验收和历史](docs/delivery/bizatlas-v2/LOCAL_RUNTIME.md#浏览器建设工作台) |
| V2.0 MCP 知识工具迁移 | [原八项工具、精确全文分页及 V2 图谱与公式](docs/delivery/bizatlas-v2/ASSISTANT_VERIFICATION.md#mcp-只读工具) |
| V2.0 批量知识导入导出 | [精确校验、草稿部分成功、恢复及授权回执](docs/delivery/bizatlas-v2/LOCAL_RUNTIME.md#浏览器批量导入导出) |
| V2.0 助手对话历史迁移 | [R81 历史、改名、续问、归档及撤回](docs/delivery/bizatlas-v2/ASSISTANT_VERIFICATION.md#v2-浏览器会话历史) |
| V2.0 系统规划推荐 | [同发行依据、排除项和精确条件依赖](docs/delivery/bizatlas-v2/LOCAL_RUNTIME.md#浏览器系统规划) |
| V2.0 规划方案授权导出 | [按项目修订复核设计证据及引用撤回](docs/delivery/bizatlas-v2/LOCAL_RUNTIME.md#浏览器系统规划) |
| V2.0 行业解决方案迁移 | [按发行浏览、组合研究包和复用于项目](docs/delivery/bizatlas-v2/LOCAL_RUNTIME.md#浏览器行业解决方案) |
| V2.0 系统规划浏览器路径 | [项目创建、固定发行选型、修订和只读历史](docs/delivery/bizatlas-v2/LOCAL_RUNTIME.md#浏览器系统规划) |
| V2.0 新发行知识修订 | [跨库精确基准、撤回与竞争发行回执](docs/delivery/bizatlas-v2/LOCAL_RUNTIME.md#从已发行知识起草) |
| V2.0 历史发行修订入口 | [精确起草、保存重读及审核冻结](docs/delivery/bizatlas-v2/LOCAL_RUNTIME.md#从已发行知识起草) |
| V2.0 发行媒体迁移 | [草稿图片替换、发行原图、导出撤回及对象恢复](docs/delivery/bizatlas-v2/LOCAL_RUNTIME.md#图片替换与发行验收) |
| V2.0 知识使用端收尾 | [地图授权研究包、正式用途详情及产品设计参考](docs/delivery/bizatlas-v2/LOCAL_RUNTIME.md#知识使用端收尾验收) · [单写者切换策略](docs/delivery/bizatlas-v2/MIGRATION_PLAN.md#切流预演与回退顺序) |
| V2.0 发行撤回跨投影复验 | [同一发行、撤回及原位点续读](docs/delivery/bizatlas-v2/RECONCILIATION_VERIFICATION.md#同一次发行及撤回的跨投影水位) |
| V2.0 业务流程收尾 | [分类、图式、历史、教学及搜索跳转](docs/delivery/bizatlas-v2/LOCAL_RUNTIME.md#业务流程收尾验收) |
| V2.0 业务能力树收尾 | [筛选、精确预览、领域百科与历史恢复](docs/delivery/bizatlas-v2/LOCAL_RUNTIME.md#能力树收尾验收) · [集中收尾台账](docs/delivery/bizatlas-v2/PROGRESS_STATE.md#业务迁移集中收尾) |
| V2.0 知识使用首批 | [地图、能力树、流程及精确详情](docs/delivery/bizatlas-v2/LOCAL_RUNTIME.md#浏览器知识使用) · [业务迁移回执](docs/delivery/bizatlas-v2/PROGRESS_STATE.md#产品业务迁移统计) |
| V2.0 知识管理浏览器迁移 | [编辑、图片、审核与撤回](docs/delivery/bizatlas-v2/LOCAL_RUNTIME.md#浏览器知识管理) · [18 项业务迁移统计](docs/delivery/bizatlas-v2/PROGRESS_STATE.md#产品业务迁移统计) |
| V1/V2 Java 注释与可读性 | [源码注释标准](docs/technical-design/08-Java工程规范与重构.md#源码注释) · [改动对照及验证](docs/technical-design/08-Java工程规范与重构.md#注释专项复验) |
| V2.0 模型接入与产品迁移 | [DeepSeek、实验重排、只读工具与浏览器取证](docs/delivery/bizatlas-v2/ASSISTANT_VERIFICATION.md#模型提供方与实验重排) · [治理出箱补投](docs/delivery/bizatlas-v2/RECONCILIATION_VERIFICATION.md#未确认出箱耗尽补投) · [产品迁移与切换门禁](docs/delivery/bizatlas-v2/PROGRESS_STATE.md#产品业务迁移统计) |
| V2.0 治理回放与目录缓存 | [治理回放和消费位点](docs/delivery/bizatlas-v2/RECONCILIATION_VERIFICATION.md#治理死信与权威原事件回放) · [固定发行目录缓存](docs/delivery/bizatlas-v2/FOUNDATION_VERIFICATION.md#固定发行目录缓存) · [Java 代码质量清单](docs/technical-design/08-Java工程规范与重构.md#java-代码质量验收清单) |
| V2.0 核心技术与 Java 异常治理 | [V1/V2 错误定义、兼容与质量门禁](docs/technical-design/08-Java工程规范与重构.md#错误编码与恢复语义) · [80 题分类检索](docs/delivery/bizatlas-v2/SEARCH_VERIFICATION.md#分类评估与段落融合) · [集中验收进度](docs/delivery/bizatlas-v2/PROGRESS_STATE.md#核心技术集中验收) |
| V2.0 核心技术集中验收 | [同快照逐查询诊断](docs/delivery/bizatlas-v2/SEARCH_VERIFICATION.md#逐查询检索诊断) · [治理逐批确认与恢复](docs/delivery/bizatlas-v2/RECONCILIATION_VERIFICATION.md#治理投影逐批确认与恢复) · [集中验收进度](docs/delivery/bizatlas-v2/PROGRESS_STATE.md#核心技术集中验收) |
| V2.0 L5 深度改造第二批 | [OpenAPI 聚合与门禁](docs/delivery/bizatlas-v2/TECH_ACCEPTANCE.md#多服务-openapi-实测) · [全文向量及融合实验](docs/delivery/bizatlas-v2/SEARCH_VERIFICATION.md#全文向量与融合复验) |
| V2.0 L5 深度改造首批 | [事件 Schema](docs/delivery/bizatlas-v2/RECONCILIATION_VERIFICATION.md#事件-schema-运行校验) · [图谱发布回执](docs/delivery/bizatlas-v2/GRAPH_VERIFICATION.md#图谱发布消费回执) · [Loki 目录排障](docs/delivery/bizatlas-v2/OBSERVABILITY_VERIFICATION.md#loki-目录排障) · [技术等级](docs/delivery/bizatlas-v2/TECH_STACK.md) |
| V2.0 长期技术资产 | [技术栈总账](docs/delivery/bizatlas-v2/TECH_STACK.md) · [服务目录](docs/delivery/bizatlas-v2/SERVICE_CATALOG.md) · [技术验收](docs/delivery/bizatlas-v2/TECH_ACCEPTANCE.md) · [V1／V2 对比](docs/delivery/bizatlas-v2/V1_V2_COMPARISON.md) · [技术亮点](docs/delivery/bizatlas-v2/TECH_HIGHLIGHTS.md) |
| V2.0 分布式迁移第二阶段 | [技术与角色盘点](docs/delivery/bizatlas-v2/TECH_STACK.md) · [全文精确授权与跨引擎验证](docs/delivery/bizatlas-v2/SEARCH_VERIFICATION.md#候选补召回与授权) · [网关配额](docs/delivery/bizatlas-v2/FOUNDATION_VERIFICATION.md#全文检索与模型入口配额) · [治理出箱](docs/delivery/bizatlas-v2/RECONCILIATION_VERIFICATION.md#治理撤回事件投递) |
| V1.0 多领域业务建设 · 探索发行 81 | [PLM、EAM、AI 应用运营与存量](docs/delivery/bizatlas-v1/DELIVERY_STATUS.md#r81-多领域知识与业务分析) · [复算和规则证据](docs/delivery/bizatlas-v1/business-acceptance/README.md#r81-跨领域复算及规则覆盖) |
| V1.0 业务助手确定性分析 · 探索发行 80 | [公式、规则与评估](docs/delivery/bizatlas-v1/business-acceptance/README.md#r80-确定性业务分析复验) |
| V1.0 ITSM 标准履约与存量复核 · 探索发行 79 | [ITSM、批量复核与运行证据](docs/delivery/bizatlas-v1/DELIVERY_STATUS.md#r79-itsm-履约与存量批量复核) |
| V1.0 APS 有限排程与改排 · 探索发行 78 | [试排、研究包与运行验收](docs/delivery/bizatlas-v1/DELIVERY_STATUS.md#r78-aps-有限排程与改排回执) |
| V1.0 生产质量放行与仓库回执 · 探索发行 77 | [证据、放行与仓库对账](docs/delivery/bizatlas-v1/DELIVERY_STATUS.md#r77-生产质量放行与仓库回执) |
| V1.0 旅游住宿、存量复核与 Java 质量收尾 · 探索发行 76 | [住宿方案、矩阵与运行回执](docs/delivery/bizatlas-v1/DELIVERY_STATUS.md#r76-旅游住宿与存量复核) · [Java 收尾及长期门禁](docs/technical-design/08-Java工程规范与重构.md#r75-后工程质量复验) |
| V1.0 Java 工程重构 · 探索发行 75 基线 | [模块、规则、查询优化及回归](docs/technical-design/08-Java工程规范与重构.md) |
| V1.0 餐饮、教育培训与行业方案入口 · 探索发行 74–75 | [交付、质量矩阵及运行验收](docs/delivery/bizatlas-v1/DELIVERY_STATUS.md#r7475-餐饮教育培训与行业方案入口) · [行业方案及来源](docs/delivery/bizatlas-v1/INDUSTRY_SOLUTIONS.md) · [固定发行 AI 专项](docs/delivery/bizatlas-v1/business-acceptance/README.md#r73-固定语料的任务证据专项) |
| V1.0 行业方案、存量深化及日常入口 · 探索发行 70–73 | [交付、质量矩阵及运行验收](docs/delivery/bizatlas-v1/DELIVERY_STATUS.md#r7073-行业方案存量质量与日常入口) · [行业方案](docs/delivery/bizatlas-v1/INDUSTRY_SOLUTIONS.md) |
| V1.0 领域扩展与存量深化 · 探索发行 68–69 | [员工异动、客服工单及 OA 会签](docs/delivery/bizatlas-v1/DELIVERY_STATUS.md#r6869-员工异动客服工单与-oa-会签) · [本地检索复验](docs/delivery/bizatlas-v1/business-acceptance/README.md#r67-后的检索复验) |
| V1.0 原工作台任务收尾 · 探索发行 62–67 | [电商、开放平台、客户经营、数据、企业经营及 SaaS 收尾](docs/delivery/bizatlas-v1/DELIVERY_STATUS.md#r6266-电商至企业经营收尾) · [全站矩阵](docs/delivery/bizatlas-v1/module-completeness-r67.tsv) · [业务与自然检索复验](docs/delivery/bizatlas-v1/business-acceptance/README.md#r67-最终业务复验) |
| V1.0 整专题收尾 · 探索发行 56–61 | [商业化、搜推广告、营销增长、B 端、C 端和会员专项](docs/delivery/bizatlas-v1/DELIVERY_STATUS.md#r5661-整专题收尾) · [BA22 及独立盲测](docs/delivery/bizatlas-v1/business-acceptance/README.md#r61-原题与独立盲测) |
| V1.0 逐栏目收尾与业务应用 · 探索发行 53–55 | [六题补齐、商业化和开放平台后台工作台](docs/delivery/bizatlas-v1/DELIVERY_STATUS.md#r5355-逐栏目收尾与自然语言检索) · [自然业务检索与最新验收](docs/delivery/bizatlas-v1/business-acceptance/README.md#r5355-原题复验) |
| V1.0 核心模块与业务应用 · 探索发行 49–52 | [广告、个人中心、新人增长及版本迁移](docs/delivery/bizatlas-v1/DELIVERY_STATUS.md#r4952-核心模块业务闭环) · [30 题与工作台回执](docs/delivery/bizatlas-v1/business-acceptance/README.md) |
| V1.0 完整模块与用户旅程 · 探索发行 46–48 | [同义词和站内实验、C 端旅程、拼团及权益履约](docs/delivery/bizatlas-v1/DELIVERY_STATUS.md#r4648-完整模块与用户旅程) |
| V1.0 薄弱项与运营补齐 · 探索发行 43–45 | [矩阵、建设任务回执、搜推广告、C 端及营销批次](docs/delivery/bizatlas-v1/DELIVERY_STATUS.md#r4345-补齐与薄弱项走查) |
| V1.0 模块完整性 · 探索发行 40–42 | [运行盘点、矩阵、注册登录、高复用模块与精确引用](docs/delivery/bizatlas-v1/DELIVERY_STATUS.md#模块完整性专项) |
| V1.0 P2M、SaaS 与接续链路 · 探索发行 37–39 | [制造、SaaS、月结和会签](docs/delivery/bizatlas-v1/DELIVERY_STATUS.md#p2msaas-与接续链路) · [六条链路和后续任务](docs/delivery/bizatlas-v1/DELIVERY_PLAN.md#企业经营的六条端到端链路) |
| V1.0 订单到收款 · 探索发行 35、36 | [企业销售、应收、审批与存量复核](docs/delivery/bizatlas-v1/DELIVERY_STATUS.md#订单到收款与审批协同) · [运行及后续建设](docs/delivery/bizatlas-v1/DELIVERY_PLAN.md#企业经营的六条端到端链路) |
| V1.0 企业经营链路 · 探索发行 33、34 | [仓储运输与存量整改](docs/delivery/bizatlas-v1/DELIVERY_STATUS.md#企业经营链路与仓运交付) · [链路验收标准](docs/knowledge-standard/08-多来源业务研究.md#跨领域链路的交付门槛) |
| V1.0 全领域扩展 · 探索发行 31、32 | [ERP 全景与企业付款对账](docs/delivery/bizatlas-v1/DELIVERY_STATUS.md#全领域扩展首批) · [长期领域任务池](docs/delivery/bizatlas-v1/DELIVERY_PLAN.md#全领域知识扩展) |
| V1.0 多来源业务研究 · 探索发行 30 | [来源审计和优惠券试点](docs/delivery/bizatlas-v1/source-research/README.md) · [编写与审核标准](docs/knowledge-standard/08-多来源业务研究.md) |
| V1.0 建设第二阶段 · 探索发行 28、29 | [七批知识与智能应用](docs/delivery/bizatlas-v1/DELIVERY_STATUS.md#v10-第二阶段) · [知识建设与复核](KNOWLEDGE_PROGRESS.md) |
| V1.0 建设首批 · 探索发行 27 | [运行与验收](docs/delivery/bizatlas-v1/DELIVERY_STATUS.md) · [履约与导入恢复](KNOWLEDGE_PROGRESS.md#探索发行-27-的履约与导入恢复) · [系统规划与 MCP](docs/technical-design/07-部署测试与实施.md#v10-规划与外部知识读取) |
| MVP 0.2 与 AI 首批 · 探索发行 25 | [网页草稿、业务助手与本地验收](docs/technical-design/07-部署测试与实施.md#mvp-02-与业务助手首批切片) · [数据分析](KNOWLEDGE_PROGRESS.md#探索发行-25-的数据分析) |
| 第 09 步 · 探索发行 24 | [CRM 客户、线索及商机](KNOWLEDGE_PROGRESS.md#探索发行-24-的-crm-客户管理) · [浏览器与编辑验收](knowledge-data/quality-reading/存量质量台账.md#整改验收口径) |
| 第 09 步 · 探索发行 23 | [优惠券四项能力与投放止损](KNOWLEDGE_PROGRESS.md#探索发行-23-的优惠券投放与预算) · [原创图片及模拟结构](docs/design-system/视觉与组件规范.md#控件和可复用组件) |
| 第 09 步 · 探索发行 18–22 | [业务正文、增强资产复用和历史阅读](KNOWLEDGE_PROGRESS.md#探索发行-1822-的存量知识与复用) · [实际验收](knowledge-data/quality-reading/存量质量台账.md#整改验收口径) |
| 第 09 步 · 探索发行 14–17 | [正文、原型和流程整改](KNOWLEDGE_PROGRESS.md#探索发行-1417-的存量知识整改) · [实际验收](knowledge-data/quality-reading/存量质量台账.md#整改验收口径) |
| 第 09 步 · Design System | [全站 Tokens、公共组件与页面模板](docs/design-system/README.md) · [设计验收](docs/design-system/检查与验收.md) |
| 第 09 步 · 探索发行 13 | [抽奖、CPS 与商业化阅读](KNOWLEDGE_PROGRESS.md#探索发行-13-的抽奖与商业化深化) · [业务任务验收](knowledge-data/quality-reading/业务任务走查.md) |
| 第 09 步 · 探索发行 12 | [营销活动流程讲解和优惠券手册](KNOWLEDGE_PROGRESS.md#探索发行-12-的流程讲解与手册) · [业务任务验收](knowledge-data/quality-reading/业务任务走查.md) |
| 第 09 步 · 探索发行 11 | [开放平台授权与回调设计走查](knowledge-data/quality-reading/开放平台授权与回调设计走查.md) · [存量质量台账](knowledge-data/quality-reading/存量质量台账.md) |
| 第 09 步 · 探索发行 10 | [存量知识质量台账](knowledge-data/quality-reading/存量质量台账.md) · [新编写与阅读规范](docs/knowledge-standard/01-知识类型与编写.md#分层阅读与内容验收) |
| 第 09 步 · 产品体验升级 | [知识探索工作区、设计中心和复用验收](docs/product-design/全站体验验收.md) |
| 第 09 步 · 探索发行 9 | [会员与积分中心 D2](knowledge-data/membership-points-depth/会员与积分中心设计走查.md) · [批次证据与下一批](KNOWLEDGE_PROGRESS.md#已验收批次与下一批) |
| 第 09 步 · 探索发行 8 | [搜索运营与广告投放设计走查](knowledge-data/discovery-system-depth/搜索运营与广告投放设计走查.md) · [系统研究包导出](docs/technical-design/07-部署测试与实施.md#系统研究包试点) · [AI 试点规划](docs/09-AI应用能力规划.md#轻量只读试点) |
| 第 09 步 · 探索发行 5–7 | [模块补齐与新增协作链路](KNOWLEDGE_PROGRESS.md#跨系统链路) · [营销活动中心设计走查](knowledge-data/marketing-campaign-center/营销活动中心设计走查.md) |
| 第 09 步 · 探索发行 3–4 | [价格、库存、履约与订单深化](KNOWLEDGE_PROGRESS.md#业务系统内容深度) · [系统设计走查](knowledge-data/commerce-order-depth/订单中心系统设计走查.md) |
| 第 09 步 · 探索发行 2 | [八专题扩展批次](KNOWLEDGE_PROGRESS.md#已验收批次与下一批) · [发行输入清单](knowledge-data/releases.json) · [模块设计参考](knowledge-data/product-design/README.md) |
| MVP 0.1 · 第 07/08 步 | [可运行知识使用闭环、局部契约修正与运行证据](docs/mvp-0.1/README.md) |
| V1.1 · 第 06 步 | [架构、物理模型、API、验证与变更](docs/technical-design/08-决策问题与验证.md#文件与阶段交接) |
| V1.1 · 第 05 步 | [内容标准、种子、知识包和文件变更](docs/knowledge-standard/07-质量验证与技术交接.md#阶段决策与文件变更) |
| V1.1 · 第 04 步 | [产品详细设计、设计取舍、阶段验证与文档变更](docs/product-design/12-设计取舍与阶段交接.md) |
| V1.1 | [八项评审响应、V1.0 至 V1.1 的差异与阶段文档变更](docs/17-V1.1设计变更与评审响应.md) |
| V1.0 | [作为后续版本基线保留的设计](docs/17-V1.1设计变更与评审响应.md#v10-到-v11-的正式变更) |

## 探索发行 26 · MVP 0.2 闭环深化

- 增加网页知识审阅、探索发行、精确图片和撤回，后续文件发行合并网页候选。
- AI 助手增加 Ollama 流式回答、停止、私有历史、六种模式、多专题检索与研究包匹配。
- 增加 Markdown 和 JSON 独立条目的批量预览、去重、草稿提交与恢复，以及建设任务和本地模型候选草稿。
- 内容与社区新增举报、处置和复核的 D2 范围素材。运行入口与范围见 [实施记录](docs/technical-design/07-部署测试与实施.md#mvp-02-与-ai-闭环深化)。
- 全站系统总览使用统一的标题区与真实统计，按分类展示功能表格、菜单树、原型、流程、指标、研发参考和缺口。详见 [系统总览模板](docs/design-system/页面与交互模式.md#业务系统总览)。
