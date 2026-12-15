# 规范条件与构拟示例分离

四张后续版本草稿，待编辑、领域责任人和授权复核。适用范围沿用原卡，陈述保留 E0 设计建议。计划日期、资格、活动口径和合同条件仍需当次记录。草稿未进入探索发行清单。精确原卡与归属的构拟场景保留，未变更发行、版本、生产数据或权限。

[结构化草稿](batch.json) · [离线原句复验夹具](passage-fixture.json) · [D18 调查](../../../docs/delivery/bizatlas-v2/P13_KNOWLEDGE.md#同题回放与盲答复核)

## 审查依据

| 本次候选 | 精确原卡与原字段 | 原摘录位置 | 构拟实例继续归属 |
| --- | --- | --- | --- |
| `rule.p2m.bom-route.boundary@2` | [生产制造批次](../../p2m-manufacturing/batch.json)，`rule.p2m.bom-route.boundary@1` 的 `body.condition`、`body.decision`、`body.counterexample` | 条件 `[29,57)`。混合句 `[58,113)` 中，资格和工装匹配为 `[83,113)`。反例 `[114,144)` | `scn.p2m.bom-route@1` 保留 80 件、每件 2 枚、版本与路线实例。规则反例继续用于独立复核 |
| `fn.p2m.bom-route.execute@2` | 同一批次，`fn.p2m.bom-route.execute@1` 的 `body.inputs`、`body.behavior`、`body.outcome` | 混合句 `[66,121)` 中，资格和工装匹配为 `[91,121)`。构拟工单结果 `[122,148)` | `scn.p2m.bom-route@1` 原样保留实例结果 |
| `fn.completeness.threshold-promotion.review@2` | [业务完整性 R45 批次](../../module-completeness-r45/batch.json)，`fn.completeness.threshold-promotion.review@1` 的 `summary`、`body.behavior`、`body.outcome`、`claims/c1` | 付款快照与兑现权益的操作 `[141,166)`。构拟金额 `[0,64)` 和 `[167,231)`。原操作字段末尾缺句号，投影与示例连成整句 | `scn.completeness.threshold-promotion@1` 保留满减假设、行级分摊及退货试算 |
| `rule.saas.subscription-change.conditions@2` | [SaaS 订阅与计费批次](../../saas-tenant-and-billing/batch.json)，`rule.saas.subscription-change.conditions@1` 的 `body.condition`、`body.decision`、`body.counterexample` | 合同算例与实际约束混合 `[38,69)`。费用预览与确认后记录混合 `[70,114)`，记录要求为 `[99,114)`。反例 `[155,188)` | `scn.saas.subscription-change@1` 保留席位、账期与费用实例。规则继续按合同区分宽限和关闭 |

位置是在同一读者 R83 冻结 Authority 摘录中从零起算的 Unicode 码点半开区间。回读沿原精确标识和实际来源摘要，私有证据入口见 [R83 运行与复验记录](../../../docs/delivery/bizatlas-v2/P13_ORACLE.md#复验与运行限制)。后续版本重写成独立完整句，原摘录的区间只用于追溯。候选对相关卡片不增新关系，迁移关系、模块和包引用要在未来发行审查中逐项决定。

## 待审正文

**rule.p2m.bom-route.boundary@2**

- 核对工单计划日是否处在冻结版本的生效区间，并确认单位换算和替代限量已获批准。
- PLM 提供批准生效回执。ERP 按工单计划日和版本生效区间展开物料清单（BOM）。制造工程师评估替代料，并核对可用工序、人员资格及工装的匹配。
- 反例沿原卡。R4虽已批准，未到生效日仍不能覆盖 R3 或沿用不适配工装。

**fn.p2m.bom-route.execute@2**

- 核对制造物料、基础单位、BOM 版本、生效起止、替代优先级、可用工序与资源。
- 核对 PLM 批准生效回执，按工单计划日和版本生效区间在 ERP 展开物料清单（BOM）。制造工程师评估替代料，并核对可用工序、人员资格及工装的匹配。
- 工单保留所用 BOM 版本、展开用量和作业路线。

**fn.completeness.threshold-promotion.review@2**

- 核对活动范围、门槛口径、优惠值、互斥规则、分摊及退款依据。
- 明确商品范围、优惠前后计入口径、叠加顺序和分摊对象。显示达标及未达原因，核对互斥规则和小数尾差。按付款快照恢复原单分摊，检查退指定行对已兑现权益的影响。
- 试算结果保留所用门槛口径，并可按付款快照回查原订单行的分摊。

**rule.saas.subscription-change.conditions@2**

- 订阅变更费用须按合同约定及适用渠道、模板、税与账单时点核对。
- 先预览变更费用，确认后记录生效日及变更前后的计费区段。续费失败到期时通知管理员，按合同约定执行宽限，宽限后可受控暂停。取消时单列到期回收和剩余费用。
- 反例沿原卡。续费已失败且权益仍在宽限期，不能用一个已取消状态覆盖账务和可用性。

能力卡 `cap.p2m.bom-route@1` 的 `body.outcome` 也有构拟版本、数量和路线。后续可核定是否沿用本批功能卡的通用输出，让精确版本和案例链接支持阅读。当前候选限两张 D18 卡及两张整句混杂已复现的卡。

## 验收与边界

- 业务认知走查分别核对批准与生效、试算与结算、订阅与权益。在案例录入中用精确版本、活动配置或合同条件锁定口径。
- 运营在同一业务对象上取得生效或账单凭证，再检查资格、分摊和宽限。缺少实际凭证时保留待核，草稿不承担现场判断。
- 研发构拟验收可复算 80 件×2 枚＝160 枚、120−18＝102、4 席×50 元/席×15/30＝100 元。三项仅解释原场景设定。
- 离线将夹具每题的 `question` 与每个 `sources` 对象传给 `ReferenceBusinessAnswer.applicablePassages`，再合并原句核对 `expectedSubstrings` 和 `forbiddenSubstrings`。每个来源的代码点区间须能从原摘录精确回读。夹具来源是草稿摘要及正文以单空格拼接，可按卡片直接复算。夹具不含发行号、权威摘要或授权回执。
- 本次为草稿文字和原句过滤验证。待发行时以真实 Java、MySQL 及浏览器按运营、产品和研发任务复核同版本披露、历史、撤回和知识包。领域事实证据及授权仍待相应责任人确认。
