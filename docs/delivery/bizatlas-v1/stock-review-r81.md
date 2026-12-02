# R81 存量栏目和原卡复核

固定 R80 和 R81 的真实 Java 发行矩阵。R80 原有模块有 501 个待评估栏目。本批核对 ERP、财务、WMS、SCM 和 SRM 的 38 个待评估栏目，18 个在原模块编排后可查，20 个继续待评估。三套新模块各有 1 个待评估栏目，R81 合计 486 个，净减 15。两版均有 6 个不适用项。

| 复用范围 | 实际编排 | 继续待核 |
| --- | ---: | --- |
| ERP 总账与单主体关账 | 8。开放流水率、银行明细、过账凭证及到账后独立勾对的权限和回溯 | 应付收款过滤和银行勾对仅用于相应分录。差异审批与所有子账截止另行验证 |
| ERP 库存、WMS 收货 | 4。生产质量放行后的入库回执、岗位权限与原请求恢复 | 适用于制造批次和质量移交。通用采购到货、普通上架和出库的权限、技术与货权交接仍按各自证据补齐 |
| ERP 主资料、分析、应付、计划、销售 | 6。供应商资格模型、应收入账范围、银行回执权限、APS 计划岗位及销售回执修订 | 分别限于各模块与上述凭证相交的实际业务段。全域主资料变更、经营指标发布和上下游独立依赖继续取证 |

存量原卡 54 张逐项核对。WMS 18 张、SCM 13 张、SRM 13 张及企业财务 9 张保留原稿，待复核项由 275 减至 222。收货质检工作台 `ux.wms.receipt-and-quality-desk@1` 的上架前提措辞与动作边界仍待编辑，继续计在积压。三套新批次的 66 张卡全部完成发行前编辑检查。正式领域核验另有回执。 [逐卡理由和余项](../../../knowledge-data/quality-reading/存量质量台账.md)

实际复读 Odoo 19 三步收货、Business Central 在途调拨、Dynamics 365 注册供应商、ERPNext 银行流水与凭证核对。以对应模块分别复核实收与可用量、独立发运与接收、邀约人与生效资格、账面分配与银行确认。示例和条款按已有来源释义保留。 [Odoo 三步收货](https://www.odoo.com/documentation/19.0/applications/inventory_and_mrp/inventory/shipping_receiving/daily_operations/receipts_three_steps.html) · [Business Central 在途调拨](https://learn.microsoft.com/en-us/dynamics365/business-central/inventory-how-transfer-between-locations) · [Dynamics 365 供应商](https://learn.microsoft.com/en-us/dynamics365/supply-chain/procurement/vendor-onboarding) · [ERPNext 银行勾对](https://docs.frappe.io/erpnext/bank-reconciliation)
