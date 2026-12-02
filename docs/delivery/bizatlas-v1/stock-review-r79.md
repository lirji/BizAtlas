# R79 企业经营栏目的批量复核

以 R78 的 34 个 ERP 待评估栏目为同一批，先按三条业务链找原卡，再逐项判断用途。已编排 9 个，有 25 个继续待评估。未取得明确行业范围的项仍保留原状态。

| 模块 | 已引用的精确参考和用途 | 待补的独立任务 |
| --- | --- | --- |
| 制造计划与工单 | `model.p2m.receipts@1` 对照计划、执行和实际凭证；`metric.p2m.yield-efficiency@1` 供车间指标；`access.manufacturing.floor.worksite-close@1` 供工厂岗位分权；`tech.manufacturing.work-step-authority@1` 核报工和冲回 | 工厂、外协及物料补给的硬依赖要按部署模式确认 |
| 主生产计划与 MRP | `model.manufacturing.aps-scheduling@1`、`metric.manufacturing.aps-scheduling@1`、`tech.manufacturing.aps-scheduling@1`，限采用有限作业排程的工厂，分别核规划输入、计划负荷及改排回执 | MRP 运行、发布和人工变更的独立职责矩阵缺少岗位证据 |
| 经营指标与归因 | `metric.finance.o2c-cash-and-aging@1` 解释可回到账务的销售回款指标；`model.finance.customer-ar-allocation@1` 回查应收及收款分配 | 指标发布权限、归因追查技术和数据依赖需补深度及真实证据 |
| 采购收货与应付匹配 | 本批复读 19 条 ERP 原卡，重点核供应商、有效收货量、净价容差、匹配修订和职责交接 | 应付复核岗位的授权细节和并发提交、冲回技术继续取证 |
| 库存、主资料、总账、总览及销售 | 已查相邻流程和候选范围，先以现有知识核对可读核心任务 | 继续补库存会计、组织主数据、总账截止与信用管理等具体角色或异常。没有充分依据认定任一栏目不适用 |

采购原卡的证据包括 Dynamics 365 的两种匹配校验、ERPNext 固定提交的原单检查及构拟企业收货冲回。19 条回执逐项按精确版本登记。未变更原卡正文。真实企业审批范围、会计期、税和仓库并发校验需由有权资料复核。 [逐卡质量台账](../../../knowledge-data/quality-reading/存量质量台账.md) · [R79 实测矩阵汇总](itsm-acceptance-r79.json)
