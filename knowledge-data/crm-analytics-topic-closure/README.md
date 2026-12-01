# 客户经营、报价交接与数据归因专题

从客户主数据与报价版本走到销售和运营指标，将权限、时点与原始业务结果分开核对。

## 客户主档、交易归并和人群更新时点 · **case.crm.customer.master-and-segment@1**

对同一个客户分别判断记录是否重复、是否允许联络及当前分层。

两条同名公司记录疑似属于同集团下不同法人；老客户近期开一张退款，运营已准备生成续约名单。

HubSpot 对同类型对象执行记录合并，所选主记录的属性一般保留。对照有赞自定义人群的多个筛选条件和部分属性的次日更新，说明主档归并与经营快照的时点有差别。

法人、集团与区域授权需实际凭证。次日更新是特定有赞条件，不能类推产品通用刷新。

合并要选择对象与主记录属性，主记录一般被保留。 [Merge records](https://knowledge.hubspot.com/records/merge-records?isappinstalled=0)

可组合条件识别客户分群。 [客户分群使用教程](https://help.youzan.com/displaylist/detail_53_53-2-276198)

部分指标数据增量为次日更新，分群并非实时。 [客户分群中自定义人群的更新逻辑是什么](https://help.youzan.com/displaylist/detail_4_4-1-49337)

## 客户核重、经营快照与续约任务 · **flow.crm.customer.scoped-merge-and-segment@1**

让负责人与分群复核人独立查到当前客户归属。

导入销售线索时出现同名并有疑似不同登记主体。

核主档；复核可触达

不同法人不因地址重合自动合并，来源晚到时保留旧切片并产生差异记录。；合并或集团关系

## 主档疑似合并与企业续约权限验收 · **check.crm.customer.scoped-merge-and-segment@1**

原主体保持独立，续约业务不复制联系人。撤销及时排除，历史原合同范围保持可读。

两个同名不同法人的账号。到期 3 家中，一家当日撤销联络，一家有历史已签合同。

用身份审核台复核不误合并，按当前用途复查静态名单和已撤名单，沿原合同继续查询。

原主体保持独立，续约业务不复制联系人。撤销及时排除，历史原合同范围保持可读。

## 企业客户分层与续约经营 · **cap.crm.account-segment-renewal@1**

用可读企业身份、合同期限及成熟信号核对分层和续约优先级。

L1

客户成功能查分群快照、逐户可联系状态与实际签署结果。

主档身份、数据访问及续约权分开。

## 线索阶段、商机成熟度与收入确认 · **case.crm.pipeline.object-and-revenue-stage@1**

核对已跟进联系人与是否成为可报价商机。

一家公司有两条线索，商机可能要回培育。另有一条机会的意向价被误记为已成交。

HubSpot 用不同对象的流程追踪线索、成交、工单等进展，并在特定配置支持阶段要求。其报价产品另外定义审批，不能从商机阶段倒推出合同有效。

漏斗权重与销售奖金、签署及收入确认需按真实企业核定。

按业务对象配置阶段，线索和商机是可区分对象。 [Set up and manage object pipelines](https://knowledge.hubspot.com/object-settings/set-up-and-customize-pipelines)

报价审批可根据折扣等条件触发，与商机阶段不同。 [Set up quote approvals](https://knowledge.hubspot.com/quotes/set-up-quote-approvals)

## 由商机回培育和依证据进入报价 · **check.crm.pipeline.stage-readiness@1**

只有 A 进入报价，未签商机金额仍不作为已确认收入，B 历史的线索证据不消失。

两个公司已提交意向。A 已确认预算和采购授权，B 只有工作邮箱且当前销售没办过合同。

确认 A 进报价，B 回培育并保留原因，核销售记录、角色和金额的报告增量。

只有 A 进入报价，未签商机金额仍不作为已确认收入，B 历史的线索证据不消失。

## 商机阶段与报价审批的分离 · **case.crm.quote.accepted-version-and-approval@1**

解释折扣审批、接受的报价和订单之间关系。

销售拟发两份不同数量的报价。旧报价 v1 审批，v2 折扣更大，已发送的旧链接可能仍被打开。

HubSpot 报价审批可按照折扣和行项目条件配置人工批准者。对象流程能展示商机阶段。构拟设计从当前获准报价与实际买家接受得到合同版本。

报价是否可撤回、电子签署、审批套餐、渠道费和法律生效均需要实际条件核验。

符合特定金额、折扣或接受方式的报价可需独立审批。 [Set up quote approvals](https://knowledge.hubspot.com/quotes/set-up-quote-approvals)

阶段用来可视化进度，不给出实际签署及收入结论。 [Set up and manage object pipelines](https://knowledge.hubspot.com/object-settings/set-up-and-customize-pipelines)

## 报价修订、审批及合同交接 · **flow.crm.quote.review-to-contract@1**

确保合同和给 ERP 的订单草案来自同一获准快照。

销售调整已批准报价的数量与折扣。

修报价；接受及签署

审批后改价须重新校验，旧签署日志可读并保留真实状态。；审核回执

## 重新报价后拒绝旧链接并以新版交接 · **check.crm.quote.review-to-contract@1**

退役旧链接只展示解释或授权历史。ERP 原样承接有权接受版本，不重复生成合同。

v1 金额 1000，获批未签；v2 850 因折扣另须复核。买家收到 v1 的打开链接。

复核当前有效范围、记录新审批，再验证旧链接和 v2 的最终签收及 ERP 原订单草案。

退役旧链接只展示解释或授权历史。ERP 原样承接有权接受版本，不重复生成合同。

## 购买事件去重和模型结构的两个门槛 · **case.analytics.events.purchase-contract@1**

解释什么是原交易标识，如何保留旧报表解释和模型的公开结构。

客户端重连重报 2 次，交易系统只有一笔有效订单。新发布把订单标识从字符串改成了不同类型。

GA4 的购买去重依据非空交易标识。同标识真实触发重复时可合并，空标识会导致误合并。dbt 合约验证模型输出列及类型，结构正确仍需业务交易账校验唯一性与时序。

渠道购买口径、归因窗口、标识空间、追踪与保留的许可需另核。

购买事件的交易 ID 唯一且应避免空白，不携带个人信息。 [Minimize duplicate key events with transaction IDs](https://support.google.com/analytics/answer/12313109?hl=en)

dbt 在模型构建阶段校验数据集列和类型，与实际业务身份及重复语义分开。 [Model contracts](https://docs.getdbt.com/docs/mesh/govern/model-contracts)

## 漏数、空标识和晚到事件需要可复算的处置 · **rule.analytics.events.purchase-contract@1**

先比交易权威，再按合法记录、去重键、时区和窗口分开隔离。报表不改旧截面，按带版本的修正明细重算差异。线上发布写事件名、字段和验证证据。

事件含空标识、无效交易或版本升级，且已有人订阅日指标。

先比交易权威，再按合法记录、去重键、时区和窗口分开隔离。报表不改旧截面，按带版本的修正明细重算差异。线上发布写事件名、字段和验证证据。

迟到的退款作为新动作关联原单，禁止把金额负值随同原成交事件重复计数。来源无法对齐时留失败和责任。

## 交易去重、晚到退款和字段变更复测 · **check.analytics.events.purchase-contract@1**

唯一购买计 1 笔，独立退款计 1 项；空标识记剔除并定位来源。记录截止窗口与旧报表。

构拟报文 4 条，包括真实成功交易、同单重发、一个空标识、后来关联原单退款。

从事件管理页按旧新版本查订单标识，先观察已去重的购买，再观察退款、空标识告警和数据构建合约。

唯一购买计 1 笔，独立退款计 1 项；空标识记剔除并定位来源。记录截止窗口与旧报表。

## 人群筛选、队列留存与转化实验的三个问题 · **case.analytics.cohort.funnel-experiment-scopes@1**

分别核当前可运营人群、达到返回条件的队列和实验组差异。

有赞运营圈选已复购客户。分析师看上周首次购买者次周还购买的数量。另一分析比较活动实验组与对照组。

有赞的组合筛选用于当次运营人群。GA4 Cohort exploration 可分别选入组与回访条件，并使用设备数据构建队列。GA4 开漏斗可从随后步骤进入，封闭漏斗从第一步进入。实验效果需额外对随机分组与观察条件负责。

GA4 产品对同一用户的设备识别、组内重复及具体窗口与其他产品不同。不能用相关性代替实验归因。

组合条件用于当前业务分群。 [客户分群使用教程](https://help.youzan.com/displaylist/detail_53_53-2-276198)

入组和返回可用不同事件，队列按设备数据和选定时间构建。 [Cohort exploration](https://support.google.com/analytics/answer/9670133?hl=en)

开放与封闭漏斗采用不同入口条件。 [Funnel exploration](https://support.google.com/analytics/answer/9327974?hl=en-SG)

## 留存分母、跨入口漏斗和实验观察验收 · **check.analytics.cohort.funnel-experiment-scopes@1**

留存演练结果为 20/100。新增 10 个中间步骤入场只适用开放漏斗口径。实验单列分组及排除说明。

构拟队列 100 台设备，20 台在第 7 天复购。另有 10 台用户从开放漏斗中间步骤进入，实验两组人数与观察窗口固定。

先锁首购日、用户或设备标识、返回条件，再核漏斗入口。两组以同一业务事实、授权范围和成熟窗口比较，并排查外部投流变化。

留存演练结果为 20/100。新增 10 个中间步骤入场只适用开放漏斗口径。实验单列分组及排除说明。

## 用户分群与队列留存 · **cap.analytics.retention-cohort@1**

按业务时间、明确主体、入组条件与返回条件计算留存，分开动态名单。

L1

读者可解释队列人数、固定期间及结果差异，能查重算和授权范围。

未成熟和不同识别口径不跨人群直接对比。

## 实验评估与经营归因 · **cap.analytics.attribution-experiment@1**

实验看同一 eligible 人群分配及独立观察，经营归因保留来源、异常和假设。

L1

能检查对照与实验的分母、窗口、有效事件和解释限制。

行为相关与因果估计需要不同依据。

## 模块验收参照

- `module.analytics.event-governance` · D2 · `check.analytics.events.purchase-contract@1`

## 存量编辑回执

- `cap.analytics.event-contract@1`。数据采集契约和业务去重的证据分开，先查事件权威和原交易。
- `cap.analytics.funnel-diagnostics@1`。入场条件、会话或设备粒度、时间窗和交易去重分别校验。
- `scn.analytics.event-break@1`。按修订、发票式回执和数据修复窗口复查累积影响，保留既有快照。
