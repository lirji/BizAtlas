# ERP 企业经营全景与采购应付复核

本批扩展 ERP 企业经营全景及跨产品采购研究。建设深度按模块和具体任务记录。金额和单据均为构拟，产品差异引用公开原文。

## 企业经营资源与单据地图 · **cap.erp.operating-map@1**

ERP 用统一主数据关联业务承诺、实体交接和财务记录，支持企业协同。部署可由一个套件或多系统组合完成。

L1

让采购、销售、仓库、生产、财务引用同一主档及行级交易来源，以便核对经营结果。

保留外部 CRM、SRM、WMS、SCM 的职责和权威状态。集团、贸易、制造的边界和适用模块需各自确认。

## 贸易与制造企业如何裁剪 ERP · **scn.erp.operating-map@1**

按实际经营流程确定一期模块，并记录可外接的系统。

实施负责人梳理一家采购原料、组装产品并向企业客户销售的构拟公司。

先确认物料、计量单位和核算组织；贯通采购收货及应付；确认销售交付及应收；有自营生产时再启用 BOM、领料和完工；最后核对库存价值和毛利。

输出角色、模块、责任凭证和分期，生产、库存和财务之间的回执独立。

## 主数据与组织基线 · **cap.erp.master-data@1**

组织、仓库、客户、供应商、物料与计量单位为业务单据提供可追溯的统一引用。

L2

将业务决策落实到负责人和可追溯单据。

多组织共享、条码变更与生效时点待研究。

ERPNext 的物料档案可保存库存计量单位和换算，以及业务默认值。 [ERPNext · Item](https://docs.frappe.io/erpnext/item)

## 跨部门切换采购包装单位 · **scn.erp.master-data@1**

一箱包含十件时，采购行保留箱数与换算快照，库存用件记账。

采购希望以箱订货，仓库继续按件盘点。

检查单位及换算、发布生效版本、保留旧订单快照、从收货回链原单位。

新订单按新规则计量，历史订单不被回写。

## 销售订单与交付 · **cap.erp.sales@1**

销售侧把报价或合同转为可承诺的交付行，跟踪出库、开票、应收和退回。

L2

将业务决策落实到负责人和可追溯单据。

信用占用、跨仓履约、退货折让和渠道归属待 D2。

ERPNext 销售订单保存客户、数量和交付约定，可据以生成 Delivery Note 或销售发票。 [ERPNext · Sales Order](https://docs.frappe.io/erpnext/sales-order)

## 企业客户拆批交货 · **scn.erp.sales@1**

同一个销售订单可以按实际发货进度追踪，开票和收款记录单独保存。

客户要求先交 30 件，剩余 70 件下周到。

确认合同与交付日期；生成首批出库并保留原销售行；核对待交余量及后续应收。

订单未交 70 件，发货和应收凭证可直接回链。

## 库存账与盘点 · **cap.erp.inventory@1**

库存账按组织、仓库、物料和适用批次记录收发存，支持核对数量和价值。

L2

将业务决策落实到负责人和可追溯单据。

在制品、寄售、库存价值重算及 WMS 库位级状态待展开。

ERPNext 可指定物料、仓库、数量和估价进行盘点调整。 [ERPNext · Stock Reconciliation](https://docs.frappe.io/erpnext/stock-reconciliation)

## 实盘与库存账差异 · **scn.erp.inventory@1**

盘点人记录实数和时点，主管核对盘点期间移动再决定是否过账。

账面 100 件，实盘 98 件，恰逢一笔未入账退库。

复核范围和冻结时点；确认期间调拨及退货；保留差异原因和审批后调整凭证。

数量变化与成本影响有来源，补登不会和盘点变成双重扣减。

## 制造计划与工单 · **cap.erp.manufacturing@1**

自营生产依据物料清单和需求计划执行工单，追踪领退料、完工和质量。

L2

将业务决策落实到负责人和可追溯单据。

委外、多层 BOM 变更、返工和成本分摊待 D2/D3。

ERPNext 工单可关联销售订单，并通过库存凭证完成在制领料与完工。 [ERPNext · Work Order](https://docs.frappe.io/erpnext/work-order)

Odoo 19 的 BOM 用以预设组件及工序，并在安装 PLM 时显示 BOM 版本。 [Odoo 19 · 物料清单](https://www.odoo.com/documentation/19.0/applications/inventory_and_mrp/manufacturing/basic_setup/bill_configuration.html)

## 订单触发小批生产 · **scn.erp.manufacturing@1**

确认可交货日期和生产版本后按实际领料与完工过账，保留损耗与余料。

待交 40 台设备，现有 10 台，计划新制 30 台。

核查可承诺库存；创建工单；领料保留物料批次；检验合格后入成品库并回报完工。

成品数量可回溯工单、版本与领用批次。

## 经营凭证与总账 · **cap.erp.general-ledger@1**

总账按核算主体及期间接收来源凭证，跨期更正和关账时间有明确责任与依据。

L2

将业务决策落实到负责人和可追溯单据。

税务处理、法定报表和企业月结政策需独立取证。

ERPNext 文档区分收货导致的库存或暂估变化，与供应商发票和付款对往来余额的影响。 [ERPNext · Accounting Entries](https://docs.frappe.io/erpnext/accounting-entries)

## 月末收货但票据翌月才到 · **scn.erp.general-ledger@1**

用当期有效收货与后续票据关联，记录企业选择的暂估或差异处理。

材料已入库，供应商发票次月到。

财务核对未开票收货列表；确认期间与审批动作；次月关联原收货办理发票，检查更正链。

经营流程可以从会计记录回看原业务对象和时点。

## 经营指标与归因 · **cap.erp.operating-analysis@1**

从源单向上聚合采购、销售、库存和成本，解释期间、粒度与口径对经营指标的影响。

L2

将业务决策落实到负责人和可追溯单据。

跨币种集团口径、实仓历史与成本重算需后续验证。

ERPNext 的 Gross Profit 报表以销售发票行展示售价、成本与毛利，成本来源因交货方式和估值而异。 [ERPNext · Gross Profit report differences](https://docs.frappe.io/erpnext/gross-profit-report-differences)

## 销售毛利与损益差额分析 · **scn.erp.operating-analysis@1**

先对齐已入账销售行、成本取数和期间，再解释其他费用与历史重算。

运营日报显示毛利上升，财务损益表没有同幅变化。

筛选同一公司和日期；从发票行查收入及成本来源；检查直发、退货和回溯库存估值重算。

差异按公式、源单和期间归类，归属不明留待复核。

## 采购应付控制的产品差异 · **case.erp.cross-product-invoice-controls@1**

比较 Odoo 19、ERPNext、金蝶云星空和 SAP S/4HANA 对可开票数量、应付来源和差异复核的做法。

具体设计题是订单已确认但仅收到部分物料时，哪些记录允许开票、审批和付款。

Odoo 根据货品开票控制区分按订单与按收货，并可启用三单匹配，修改已成草稿的账单会标为 Exception 并可继续复核。ERPNext 提供收货、订单和直录路径，前置校验受设置影响。金蝶产品应付单可来自订单、收料、入库或退料。SAP 功能范围描述数量、价格和会计维度的发票校验。共同点是保留单据和差异去向。

这些行为是各产品在所述功能、版本和设置下的公开证据。集团间结算、服务验收、先票后货、税额分摊和本地法定处理需单独核验。

Odoo 19 可按已订购或已收货数量生成供应商账单草稿，启用三单匹配后，部分收货时以已收数量生成草稿。编辑草稿发生差异时标为 Exception，产品不阻止该编辑。 [Odoo 19 · 采购开票控制与三单匹配](https://www.odoo.com/documentation/19.0/applications/inventory_and_mrp/purchase/manage_deals/control_bills.html)

ERPNext 支持基于收货凭证和直接建立采购发票的不同入口。 [ERPNext · Purchase Invoice](https://docs.frappe.io/erpnext/purchase-invoice)

金蝶应付单可将一张单据配置为多个到期日及对应金额。 [应付单](https://help.open.kingdee.com/dokuwiki/doku.php?id=%E5%BA%94%E4%BB%98%E5%8D%95)

金蝶应付款管理手册区分入库或订单等应付确认时点。 [应付款管理](https://help.open.kingdee.com/dokuwiki_std/doku.php?id=%E5%BA%94%E4%BB%98%E6%AC%BE%E7%AE%A1%E7%90%86)

金蝶公开手册列出采购订单、收料、入库和退料可作为生成应付单的依据。 [采购管理](https://help.open.kingdee.com/dokuwiki_std/doku.php?id=%E9%87%87%E8%B4%AD%E7%AE%A1%E7%90%86)

SAP S/4HANA 2025 的功能范围说明了采购后的供应商发票及准确性校验。 [SAP S/4HANA 2025 功能范围 · 发票校验](https://help.sap.com/doc/e2048712f0ab45e791e6d15ba5e20c68/2025/en-US/FSD_OP2025_latest.pdf#page=168)

## ERPNext 固定版本采购行校验与凭证衔接 · **case.erp.erpnext-previous-document-checks@1**

从源码核对发票引用原采购或收货行后的字段比较，分清产品实现和企业匹配规则。

固定 ERPNext v15 提交，分别查看收货提交与发票的前序凭证校验。

收货提交保存订单和库存相关状态。发票校验比较前序单供应商、公司、币别及行物料单位，启用采购保价设置时对非退货应用前序费率校验。发票号查重依赖系统设置。

该快照提供产品实现证据。数据库并发唯一约束、特殊税票、收货冲回会计以及用户实际配置仍需按部署验证。

ERPNext v15 对订单与收货引用比较供应商、公司、币别、物料和计量单位，发票号查重与按原价校验各自受设置影响。 [ERPNext v15 · PurchaseInvoice.validate_with_previous_doc](https://github.com/frappe/erpnext/blob/9bab8ce692fe3e63094e61a65f9ea0fefd0c0095/erpnext/accounts/doctype/purchase_invoice/purchase_invoice.py#L533)

ERPNext v15 的收货提交处理前序单状态、库存台账与适用总账。 [ERPNext v15 · PurchaseReceipt.on_submit](https://github.com/frappe/erpnext/blob/9bab8ce692fe3e63094e61a65f9ea0fefd0c0095/erpnext/stock/doctype/purchase_receipt/purchase_receipt.py#L401)

ERPNext 文档将采购承诺、到货、应付建账和付款用不同单据表达。 [ERPNext · Purchase Receipt](https://docs.frappe.io/erpnext/purchase-receipt)

## 提交应付挂起复核决定 · **fn.erp.submit-invoice-hold-disposition@1**

将差异行转给采购、仓库或应付责任岗，复核依据变化时保留新旧版本。

采购行、有效收货行快照、发票行、复核策略、权限和原挂起决定。

先确认差异属于数量、价格、币别或重复票据；仅按负责范围收集更正证据并重新计算。同一行重提时比较上次版本。

生成复核决定、未解项和当时的匹配依据。复核通过后按组织策略进入应付确认。

## 按采购模式决定应付复核凭证 · **rule.erp.prepayment-and-receipt-branch@1**

在物料收货、服务验收或批准预付场景保留不同来源及责任。

采购行策略为已收数量、服务验收或合同批准预付，且审批范围与账套一致。

物料用有效收货与剩余匹配量，服务按验收或合同里程碑。批准预付记录预付引用和后续核销计划，独立跟踪应付。

部分到货且票据请求全量时，冻结超出的量。未批准的提前付款不直接归为预付，交给负责岗。

## 验收部分收货、冲回与应付复核 · **check.erp.receipt-hold-release-on-revision@1**

检查收货更正后的余量、重复提交和可追溯记录。

构拟采购 100 件，有效收货 60 件，票据 100 件，之后退回已收中的 5 件。

先提交差异，再登记负向收货，刷新同一应付行。并行提交两次相同版本的决定。

由 60 件减至 55 件可匹配；45 件待核；第二次提交复用已有决定或返回版本冲突，旧决定仍可查。

## 采购应付差异复核台 · **ux.erp.ap-hold-workbench@1**

一页核对来源快照、剩余量、挂起原因和更正去向。

从发票行钻取采购承诺和仓储有效收货，标出可处理的差异。

应付协同 / 发票匹配 / 挂起与复核

左侧待办与筛选，主体为订单、收货、发票行三栏，底部保留复核记录。

应付票据行用于回到供应商票据与行号。复核状态用于筛选未到货、价格差异或已复核。可匹配数量用于对照有效收货减有效分配并展示单位。有效收货修订用于发现更正后加载最新数量。按状态及主单标识筛选，订单和回执可回链。

登记挂起前核对票据、来源快照及责任已确认，完成后保存原因与经办人。基于更正重新匹配前核对原挂起未结案且存在新回执，完成后生成新复核决定。

来源暂不可用时保留本次记录且暂停生成付款准备，恢复方式为等待仓储或采购完成更正后重新加载。依据版本已变时展示最新有效收货数量，恢复方式为刷新数据再提交。

基于组织和职责限定查询、转派和确认，记录时间与原因。
