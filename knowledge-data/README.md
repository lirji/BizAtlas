# BizAtlas 标准化知识数据

[Project overview](../README.md) · [项目首页](../README_CN.md) · [贡献指南](../CONTRIBUTING.md)

[知识台账](../KNOWLEDGE_PROGRESS.md) 维护各专题的当前数量、建设缺口、验证和同步记录。[发行计划](releases.json) 指明各期的目录、来源、交换批次、包和设计样例。现有内容均为探索候选，E1 表示有公开一手资料支持的观察。正式采用需领域核验和发布判定。

| 内容 | 入口 |
| --- | --- |
| 模块岗位设计与异常走查 | [R43 广告、购物车与买赠](module-completeness-r43/README.md) · [R44 调试、佣金、库存及反馈](module-completeness-r44/README.md) · [R45 召回、推荐、商详和促销](module-completeness-r45/README.md) |
| 业务地图与系统模块 | [目录说明](catalogs/README.md) · [当前机器目录](catalogs/index.json) |
| 电商交易 | [原店铺试编](ecommerce/README.md) · [店铺、商品、订单、支付及售后](ecommerce-foundation/README.md) |
| 实物电商售后 | [部分退货与分笔退款](commerce-partial-refund-depth/README.md) · [售后中心研究包第 2 版](packages/module.aftersale-center.v2.json) |
| 电商业务系统 | [价格、库存与履约](ecommerce-commerce-support/README.md) · [订单与跨系统协作](commerce-order-depth/README.md) · [订单中心系统设计走查](commerce-order-depth/订单中心系统设计走查.md) |
| 营销增长 | [优惠券及抽奖扩展](marketing-foundation/README.md) · [优惠券投放、预算与核销](coupon-operations/README.md) · [活动中心与权益履约](marketing-campaign-center/README.md) · [营销系统设计走查](marketing-campaign-center/营销活动中心设计走查.md) |
| 搜索推荐广告 | [原搜推广试编](search-recommendation/README.md) · [查询治理](discovery-foundation/README.md) · [搜索运营与广告投放 D2](discovery-system-depth/README.md) · [设计走查](discovery-system-depth/搜索运营与广告投放设计走查.md) |
| B 端通用能力 | [原列表试编](b-end/README.md) · [表单、详情、导入和待办](b-end-foundation/README.md) |
| C 端应用场景 | [结算恢复与确认](consumer-foundation/README.md) |
| 用户及会员 | [账户生命周期](membership-foundation/README.md) · [会员与积分中心 D2](membership-points-depth/README.md) · [设计走查](membership-points-depth/会员与积分中心设计走查.md) |
| 商业化运营 | [订阅与账单](commercial-foundation/README.md) |
| 开放平台 | [订阅事件交付](open-platform-foundation/README.md) · [Webhook 重投验收](commerce-order-depth/README.md#webhook-重投与乱序核对验收) |
| CRM 客户管理 | [客户档案、销售线索与商机交接](crm-sales-workspace/README.md) · [CRM 线索运营研究包](packages/module.crm-lead-operations.json) |
| 数据分析 | [事件治理与结算漏斗](analytics-events-funnel/README.md) · [行为事件与漏斗研究包](packages/module.analytics-funnel.json) |
| 企业经营 | [ERP 全景与采购应付复核](erp-business-landscape/README.md) · [供应商付款与银行对账](enterprise-payables-and-bank/README.md) · [建设方案组合](packages/solution.enterprise-procure-to-bank.json) |
| 仓储运输 | [WMS 波次出库](warehouse-outbound-handoffs/README.md) · [TMS 签收、逆向与运费对账](transport-delivery-and-freight/README.md) · [仓运一体化方案](packages/solution.warehouse-transport.json) |
| 订单到收款与通用审批 | [企业报价、授信与分批交付](o2c-sales-commitment/README.md) · [企业应收、收款与经营对账](o2c-receivable-settlement/README.md) · [企业 O2C 方案](packages/solution.enterprise-o2c.json) · [通用审批流转](collaboration-approval-routing/README.md) |
| 生产制造与 SaaS | [计划、MES 与 QMS](p2m-manufacturing/README.md) · [企业租户、计费与客户成功](saas-tenant-and-billing/README.md) · [P2M 方案](packages/solution.p2m-manufacturing.json) · [SaaS 方案](packages/solution.saas-enterprise.json) |
| 制造专业系统 | [PLM 工程变更与生产交接](plm-engineering-change/README.md) · [EAM 维修与复机](eam-maintenance-handoff/README.md) · [P2M 第 3 版](packages/solution.p2m-manufacturing.v3.json) |
| AI 应用平台 | [应用发布、渠道验收与运行运营](ai-application-platform-release-operations/README.md) · [模块知识包](packages/module.ai-application-platform-release-operations.json) |
| 旅游出行与人力资源 | [景区分时票务](travel-attraction-admission/README.md) · [考勤更正至薪资期次](hrm-attendance-correction/README.md) |
| 行业解决方案 | [方案组合与入口](../docs/delivery/bizatlas-v1/INDUSTRY_SOLUTIONS.md) · [餐饮堂食点单与结账](restaurant-table-service/README.md) · [培训班级排课与课消](education-training-lesson-credits/README.md) |
| 记录到报告与并行审批 | [月结、来源凭证与管理报表](r2r-month-close/README.md) · [会签、或签及流程版本](oa-parallel-approval/README.md) |
| 模块菜单及页面 | [设计资产](product-design/README.md) |
| 可复用知识包 | [清单](packages/README.md) · [解析与消费](../docs/knowledge-standard/05-知识包与AI消费.md) |
| 来源与待核 | [来源登记与研究](sources/README.md) · [待追证研究](drafts/README.md) |
| 广度及链路扩展 | [86 个模块覆盖走查](non-commerce-foundations/知识覆盖走查.md) · [搜推广告、B/C 端与用户增长](non-commerce-foundations/README.md) · [商业化、开放平台与数字交付](cross-system-expansion/README.md) |

卡片通过稳定 ID 和精确版本引用。读取最新批次应按发行计划加载词表及旧版本依赖。Markdown 阅读页由卡片内容展开。交换用 Markdown 见 [等价示例](../fixtures/import/normal.md)。

原创 PNG 存在 `illustrations/`。由发行的阅读数据记录素材版本、适用范围和标注，打开图片时检查空间、用途、发行及卡片可读性。
