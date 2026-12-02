# PLM 工程变更与生产交接研究

2026-12-02 逐页核对中文、英文操作文档及固定提交。研究覆盖单一离散装配厂区的设计物料、工程清单修订、日期生效及 ERP/MES 接收。目标任务是工程变更协调员收到部件替换申请后，能区分待换版生产订单与须沿旧版本完成的在制订单。R80 的 `cap.p2m.bom-route@1` 已负责制造展开，`flow.manufacturing.aps-scheduling@1` 已负责排程更新；本批建设它们的 PLM 输入与工程变更发布交接。 [知识批次](../../../../knowledge-data/plm-engineering-change/README.md)

## 同一生产换版问题的产品证据

| 产品与访问 | 可定位的一手观察 | 版本与适用边界 |
| --- | --- | --- |
| 金蝶云产品手册 · 中文公开页面 | §1.3–1.4 可按对象配置影响评估规则和权限。§3 的申请单可评估库存、订单等影响。§4 从审核、修改临时新版、审核并生效到下推，区分立即、按日期及用完旧料三种策略。立即策略可删子项，按日期支持新增和修改，用完旧料仅针对修改且用替代料关系表达。 [设计变更管理手册](https://help.open.kingdee.com/dokuwiki/doku.php?id=%E8%AE%BE%E8%AE%A1%E5%8F%98%E6%9B%B4%E7%AE%A1%E7%90%86) | 公开页未标具体版本或套餐。真实授权、旧料优先条件和下游回执格式待厂商或工厂样本。 |
| Dynamics 365 Supply Chain Management · 公开操作演练、页面及政策 | 操作演练分别展示工程实体中的新版本、BOM 行差异、审批与处理，以及运营实体 `Open product releases` 的待接受列表和版本、生效日期。人工接受时，运营方可以评审或拒收，并在政策允许时选择接收结构、有效期与激活。自动接受是另一配置。 [操作演练](https://learn.microsoft.com/en-us/dynamics365/supply-chain/engineering-change-management/engineering-scenarios) · [发布策略](https://learn.microsoft.com/en-us/dynamics365/supply-chain/engineering-change-management/release-product-structure) | 操作演练为官方演练及界面观察。目标企业是否开启手工接受、版本交易维度及当地模板在试点核验。 |
| Odoo 19 PLM · 公开操作文档 | 在 ECO 中创建清单修订，查看设计差异。并行 ECO 的原基线被改变时，文档示例可通过 `Apply Rebase` 纳入已生效的变化。看板阶段可以配置必需审批者，也可创建关闭但不应用变更的阶段。 [版本操作与重设基线](https://www.odoo.com/documentation/19.0/applications/inventory_and_mrp/plm/manage_changes/version_control.html) · [阶段与审批配置](https://www.odoo.com/documentation/19.0/applications/inventory_and_mrp/plm/manage_changes/eco_type.html) | 版本操作文档和公开产品能力页对待处理、既有及在制工单的表述口径有差别，具体工单状态在有权限的产品环境确认。 [公开产品能力](https://www.odoo.com/app/plm-features) |
| ERPNext v15 · 官方仓库、GPL-3.0 固定提交 `9bab8ce692fe3e63094e61a65f9ea0fefd0c0095` | `validate_bom_items` 校验物料、公司和币种一致且目标清单已提交、已启用，`on_submit` 提交后入队，`run_replace_bom_job` 记录后台进度和结果。工单按对应 `bom_no` 加载工序和计划物料。 [BOM 更新源代码](https://github.com/frappe/erpnext/blob/9bab8ce692fe3e63094e61a65f9ea0fefd0c0095/erpnext/manufacturing/doctype/bom_update_log/bom_update_log.py#L58-L156) · [工单源代码](https://github.com/frappe/erpnext/blob/9bab8ce692fe3e63094e61a65f9ea0fefd0c0095/erpnext/manufacturing/doctype/work_order/work_order.py#L1434-L1471) | 这两处代码定位于制造清单更新与工单展开。工程审批和外部接收为独立集成问题。源码只做释义及链接。 |

金蝶和 Dynamics 365 说明了工程侧发布、工厂接收及有效时点可能采用不同配置。Odoo 的操作演练说明并行编制需要复查基线。ERPNext 的代码说明接受与工单实际采用的对象可分别追踪。BizAtlas 将这些设计取舍落在适用范围、状态和证据上。下表的双端确认、原键重试设计为候选规则。正式领域验证待制造工程、计划、仓库与 MES 运行人员核对真实配置和业务凭证。

## 岗位办理及构拟 EC-441 验收

| 条件 | 操作或结果 | 核对人 |
| --- | --- | --- |
| ECR-83 反馈 A1 厂 BRACKET-A 的夹扣设计需要调整 | 打开影响评估，保存 R06 快照，核对采购、库存和在制。W40 有 40 件、W20 有 20 件且未下达。W30 已开工 30 件。 | 设计工程师与变更协调员 |
| EC-441 审批及范围齐备 | 在工程变更单查 R07、MB-62、WI-07 和 A1 计划生效时点 12 月 3 日 08:00（UTC+08:00）；发布后记录两端原发布业务键。 | 制造工程、审批与发布岗 |
| ERP 接受，MES 拒绝，原因 WI-07 缺映射 | 行级展示部分接收，W40 与 W20 共 60 件待确认；车间继续保留 W30 的 R06 快照。 | ERP 主数据岗与 MES 主管 |
| MES 目标侧配置修复，原发布内容与范围保持一致 | 原键先查询。已确认拒绝的 MES 行经授权重试，记录新尝试号。当前发布范围只按权威业务回执统计，同键持续返回当前结果。 | 发布协调员 |
| 两端匹配且已达计划生效时点，两单仍未下达 | W40 与 W20 切至新版，计划新夹扣 (40＋20)×2＝120 个。W30 依现有 R06 保留原计划 30×2＝60 个旧夹扣。 | 计划员、MES 主管 |
| 超时、回执重复、旧修订或新内容指纹 | 超时继续查原键，旧回执只记审计，同键不同内容报告冲突。来源单据或批准范围变化按原流程重新评估。 | 发布协调员及研发验收 |

原型使用构拟对象及原创版本关系图，第三方截图及品牌素材只引用公开出处。所有产品证据为 E1；候选流程、交接规则及构拟数据为 E0。实读不等于登录操作或工厂试点。已开工作业变更、旧料优先、双向替代、序列号生效、跨厂变更、法规责任以及 ERP/MES 外部接口仍待分别取证。 [知识与精确引用](../../../../knowledge-data/plm-engineering-change/README.md) · [原创图](../../../../knowledge-data/illustrations/plm-engineering-change-v1.png)
