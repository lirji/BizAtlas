# 知识包索引

各文件是精确引用清单。用本地校验器输出授权研究资料，使用方再按其场景核对许可。 [知识包规范](../../docs/knowledge-standard/05-知识包与AI消费.md)

| 知识包 | 范围 |
| --- | --- |
| [商家与店铺领域学习包](domain.store.json) | 浏览店铺从准入到退出的生命周期，研究门槛。 |
| [店铺准入与复审模块](module.store-admission.json) | 理解入驻、材料、初审、补件和到期复审。 |
| [营销抽奖研究包](topic.draw.json) | 演练活动、机会、奖池约束与发放补偿。 |
| [管理列表设计参考](design.management-lists.json) | 比较字段、交互、异常、权限与导出。 |
| [多商家店铺建设参考组合](solution.marketplace-shop.json) | 限定多商家平台，预览准入、经营状态与申诉的功能路径。 |
| [企业 ERP 采购与资金对账建设组合](solution.enterprise-procure-to-bank.json) | 复用 ERP、SRM、WMS、付款与银行对账精确版本，提供分期和岗位验收。 |
| [仓储运输一体化建设方案](solution.warehouse-transport.json) | 复用仓库、运输、供应链调拨与本币财务，包含分批签收、逆向和运费证据。 |
| [企业订单到收款建设方案](solution.enterprise-o2c.json) | 从 CRM 报价、ERP 授信和仓运回单推导业务应收、部分及合并核销、折让和对账，含岗位菜单、验收和前置依赖。 |
| [企业报价与合同](module.crm-quote-contract.json) · [授信与分批交付](module.erp-sales-o2c.json) · [客户应收与收款](module.finance-customer-o2c.json) | 按系统引用可冻结的版本、业务规则、功能、岗位页面和适用边界。 |
| [通用审批流转](module.approval-routing.json) | 复用提交快照、审批转派、并发检查、撤回、回执和超期治理。 |
| [P2M 计划到生产](solution.p2m-manufacturing.json) | 以独立 MRP、MES、QMS 的岗位与凭证走查离散装配，连接 ERP、WMS 与制造成本。 |
| [SaaS 企业服务](solution.saas-enterprise.json) | 租户生命周期、企业角色、套餐与续费、混合计费及客户运营，保留各状态的原始回执。 |
| [R2R 月结](module.r2r-close.json) · [OA 并行会签](module.oa-parallel.json) | 在限定范围内按原单据重放关账、报表版本、多人意见、审批决定与业务回执。 |
| [搜索推荐广告研发参考](ai.search-discovery.json) | 面向 AI 提供搜索、推荐、广告机制及回退的候选资料。 |


## 探索发行 2 的研究包

- [店铺管理](module.shop-operations.json)、[商品中心](module.product-center.json)、[订单中心](module.order-center.json)、[支付中心](module.payment-center.json)、[售后中心](module.aftersale-center.json)。
- [优惠券系统](module.coupon-system.json)、[抽奖运营与补偿](module.draw-operations.json)、[运营工作台及导入](module.backoffice-patterns.json)。

在仓库根目录使用 `python3 scripts/verify_knowledge.py --package pkg.module.order-center@1` 展开卡片、关系和公开来源。旧包使用登记词表同期的关系要求，新增包自带新增关系及必要精确依赖。
