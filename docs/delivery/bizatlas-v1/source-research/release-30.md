# 探索发行 30 · 来源覆盖审计

登记 86 条来源，对应 84 个去重 URL。其中 84 条登记被卡片陈述或关系直接引用。
共 636 张卡片和 827 条关系。89 张卡片有 E1/E2 支持，547 张没有。E1 陈述 102 条，E2 陈述 0 条。
141 个模块中，87 个没有直接支持的卡片。
已登记原创图 4 张，与外部视觉证据独立统计。
现有发行没有逐卡创作者方式字段。E0 或缺少支持均不能推定为 AI 生成。

## 探测及集中度

探测时间 2026-12-01T01:12:30.613336+00:00。响应分布 RESPONDED 82、RESTRICTED 2。
HTTP 响应与跳转需人工核对文档内容。URL 别名见同发行 JSON 回执。

| 出版者组 | 去重 URL | 支持的独立陈述 |
| --- | ---: | ---: |
| Shopify | 35 | 40 |
| Google | 11 | 16 |
| Microsoft | 6 | 7 |
| Stripe | 5 | 7 |
| HubSpot | 4 | 5 |
| Saleor | 4 | 4 |
| mall | 3 | 4 |
| Algolia | 2 | 2 |
| Baymard Institute | 2 | 2 |
| Block | 2 | 3 |
| Discourse | 2 | 1 |
| 有赞 | 2 | 3 |
| Amazon | 1 | 2 |
| McDonald’s | 1 | 1 |
| OWASP | 1 | 1 |
| Odoo | 1 | 2 |
| Snowplow | 1 | 1 |
| 京东 | 1 | 1 |

## 覆盖矩阵

国内、海外及开源按不同研究产品计，其余列按不同直接支持来源 URL 计。同一来源可计入适用的研究职责。0 表示该发行没有对应的直接证据。研究目录的候选和未连到陈述的研究资料独立维护。

### 专题

| 项目 | 有来源/全部 | 国内 | 海外 | 开源 | 帮助 | 规则 | API | 产品 | 运营 | 经营 | 研发 | 研究 | 视觉 | 案例 | 实现 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 电商交易 `ecommerce` | 23/206 | 0 | 3 | 0 | 18 | 0 | 3 | 18 | 18 | 1 | 3 | 0 | 0 | 0 | 0 |
| 营销增长 `marketing` | 16/95 | 2 | 3 | 2 | 10 | 3 | 1 | 13 | 11 | 0 | 7 | 2 | 5 | 2 | 5 |
| 搜索推荐广告 `discovery` | 16/77 | 0 | 4 | 0 | 6 | 3 | 1 | 6 | 9 | 5 | 3 | 2 | 0 | 0 | 0 |
| B 端通用能力 `b-end` | 4/40 | 0 | 1 | 0 | 4 | 0 | 0 | 4 | 4 | 0 | 0 | 0 | 0 | 0 | 0 |
| C 端应用场景 `c-end` | 2/18 | 0 | 1 | 0 | 2 | 0 | 0 | 2 | 2 | 0 | 0 | 0 | 0 | 0 | 0 |
| 用户及会员 `membership` | 6/33 | 0 | 2 | 0 | 2 | 0 | 2 | 2 | 2 | 0 | 3 | 1 | 0 | 0 | 0 |
| 商业化运营 `commercialization` | 2/19 | 0 | 1 | 0 | 1 | 0 | 1 | 1 | 1 | 0 | 1 | 0 | 0 | 0 | 0 |
| 开放平台 `open-platform` | 4/20 | 0 | 1 | 0 | 0 | 0 | 4 | 0 | 0 | 0 | 4 | 0 | 0 | 0 | 0 |
| CRM 客户管理 `crm` | 3/23 | 0 | 1 | 0 | 4 | 0 | 0 | 4 | 4 | 2 | 0 | 0 | 0 | 0 | 0 |
| 数据分析 `analytics` | 3/15 | 0 | 2 | 0 | 1 | 0 | 1 | 1 | 1 | 1 | 1 | 0 | 0 | 0 | 0 |
| 内容与社区 `community` | 1/12 | 0 | 1 | 0 | 1 | 0 | 0 | 1 | 1 | 0 | 0 | 0 | 0 | 0 | 0 |
| WMS 仓储管理 `wms` | 3/18 | 0 | 2 | 0 | 2 | 0 | 0 | 2 | 2 | 0 | 0 | 0 | 0 | 0 | 0 |
| ERP 企业资源管理 `erp` | 3/18 | 0 | 1 | 0 | 2 | 0 | 0 | 2 | 2 | 0 | 0 | 0 | 0 | 0 | 0 |
| SCM 供应链协同 `scm` | 1/14 | 0 | 1 | 0 | 1 | 0 | 0 | 1 | 1 | 0 | 0 | 0 | 0 | 0 | 0 |
| SRM 供应商管理 `srm` | 1/14 | 0 | 1 | 0 | 1 | 0 | 0 | 1 | 1 | 0 | 0 | 0 | 0 | 0 | 0 |
| OA 企业协同 `oa` | 1/14 | 0 | 1 | 0 | 1 | 0 | 0 | 1 | 1 | 0 | 0 | 0 | 0 | 0 | 0 |

### 主归属领域

| 项目 | 有来源/全部 | 国内 | 海外 | 开源 | 帮助 | 规则 | API | 产品 | 运营 | 经营 | 研发 | 研究 | 视觉 | 案例 | 实现 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 商家与店铺 `domain.shop` | 5/32 | 0 | 2 | 0 | 5 | 0 | 0 | 5 | 5 | 1 | 0 | 0 | 0 | 0 | 0 |
| 商品及服务 `domain.product` | 2/25 | 0 | 1 | 0 | 1 | 0 | 1 | 1 | 1 | 0 | 1 | 0 | 0 | 0 | 0 |
| 交易订单 `domain.order` | 6/70 | 0 | 1 | 0 | 6 | 0 | 0 | 6 | 6 | 0 | 0 | 0 | 0 | 0 | 0 |
| 支付收退款 `domain.payment` | 3/16 | 0 | 1 | 0 | 0 | 0 | 2 | 0 | 0 | 0 | 2 | 0 | 0 | 0 | 0 |
| 物流与交付 `domain.delivery` | 3/27 | 0 | 1 | 0 | 3 | 0 | 0 | 3 | 3 | 0 | 0 | 0 | 0 | 0 | 0 |
| 售后与争议服务 `domain.aftersale` | 3/20 | 0 | 2 | 0 | 2 | 0 | 1 | 2 | 2 | 0 | 1 | 0 | 0 | 0 | 0 |
| 价格与价目管理 `domain.pricing` | 1/11 | 0 | 1 | 0 | 1 | 0 | 0 | 1 | 1 | 0 | 0 | 0 | 0 | 0 | 0 |
| 库存与可售量 `domain.inventory` | 2/11 | 0 | 1 | 0 | 2 | 0 | 0 | 2 | 2 | 0 | 0 | 0 | 0 | 0 | 0 |
| 供应链协同 `domain.supply` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 财务与结算 `domain.billing` | 3/17 | 0 | 1 | 0 | 2 | 0 | 1 | 2 | 2 | 0 | 1 | 0 | 0 | 0 | 0 |
| 客户服务 `domain.support` | 0/3 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 内容与评价 `domain.reputation` | 0/2 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 风险控制 `domain.risk` | 0/2 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 产品分析与事件治理 `domain.analytics` | 3/17 | 0 | 2 | 0 | 1 | 0 | 1 | 1 | 1 | 1 | 1 | 0 | 0 | 0 | 0 |
| 营销增长 `domain.marketing` | 16/94 | 2 | 3 | 2 | 10 | 3 | 1 | 13 | 11 | 0 | 7 | 2 | 5 | 2 | 5 |
| 实验评估 `domain.experiment` | 0/2 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 搜索与发现 `domain.search` | 4/30 | 0 | 3 | 0 | 3 | 0 | 0 | 3 | 3 | 1 | 1 | 1 | 0 | 0 | 0 |
| 推荐与分发 `domain.reco` | 1/5 | 0 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 1 | 1 | 1 | 0 | 0 | 0 |
| 广告与商业化 `domain.ads` | 11/46 | 0 | 1 | 0 | 3 | 3 | 1 | 3 | 6 | 3 | 1 | 0 | 0 | 0 | 0 |
| 会员与权益 `domain.member` | 4/28 | 0 | 2 | 0 | 1 | 0 | 2 | 1 | 1 | 0 | 2 | 0 | 0 | 0 | 0 |
| 通用运营后台 `domain.admin` | 3/32 | 0 | 1 | 0 | 4 | 0 | 0 | 4 | 4 | 0 | 0 | 0 | 0 | 0 | 0 |
| 权限与审计 `domain.access` | 1/4 | 0 | 1 | 0 | 0 | 0 | 1 | 0 | 0 | 0 | 1 | 0 | 0 | 0 | 0 |
| 审批协同 `domain.approval` | 0/3 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 用户身份与账户 `domain.account` | 2/6 | 0 | 1 | 0 | 1 | 0 | 0 | 1 | 1 | 0 | 1 | 1 | 0 | 0 | 0 |
| 线索与销售转化 `domain.sales` | 0/2 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 开放平台与集成 `domain.integration` | 3/17 | 0 | 1 | 0 | 0 | 0 | 3 | 0 | 0 | 0 | 3 | 0 | 0 | 0 | 0 |
| 客户关系与销售作业 `domain.crm` | 3/23 | 0 | 1 | 0 | 4 | 0 | 0 | 4 | 4 | 2 | 0 | 0 | 0 | 0 | 0 |
| 社区内容治理 `domain.community` | 1/12 | 0 | 1 | 0 | 1 | 0 | 0 | 1 | 1 | 0 | 0 | 0 | 0 | 0 | 0 |
| WMS 仓储管理 `domain.wms-inbound` | 3/18 | 0 | 2 | 0 | 2 | 0 | 0 | 2 | 2 | 0 | 0 | 0 | 0 | 0 | 0 |
| ERP 企业资源管理 `domain.erp-procurement` | 3/18 | 0 | 1 | 0 | 2 | 0 | 0 | 2 | 2 | 0 | 0 | 0 | 0 | 0 | 0 |
| SCM 供应链协同 `domain.supply-transfer` | 1/14 | 0 | 1 | 0 | 1 | 0 | 0 | 1 | 1 | 0 | 0 | 0 | 0 | 0 | 0 |
| SRM 供应商管理 `domain.supplier-qualification` | 1/14 | 0 | 1 | 0 | 1 | 0 | 0 | 1 | 1 | 0 | 0 | 0 | 0 | 0 | 0 |
| OA 企业协同 `domain.office-expense-approval` | 1/14 | 0 | 1 | 0 | 1 | 0 | 0 | 1 | 1 | 0 | 0 | 0 | 0 | 0 | 0 |

### 系统模块

| 项目 | 有来源/全部 | 国内 | 海外 | 开源 | 帮助 | 规则 | API | 产品 | 运营 | 经营 | 研发 | 研究 | 视觉 | 案例 | 实现 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 商家管理 `module.ecommerce.merchant` | 1/3 | 0 | 1 | 0 | 1 | 0 | 0 | 1 | 1 | 0 | 0 | 0 | 0 | 0 | 0 |
| 店铺管理 `module.ecommerce.store` | 5/32 | 0 | 2 | 0 | 5 | 0 | 0 | 5 | 5 | 1 | 0 | 0 | 0 | 0 | 0 |
| 商品中心 `module.ecommerce.catalog` | 2/22 | 0 | 1 | 0 | 1 | 0 | 1 | 1 | 1 | 0 | 1 | 0 | 0 | 0 | 0 |
| 类目属性 `module.ecommerce.category` | 1/3 | 0 | 1 | 0 | 1 | 0 | 0 | 1 | 1 | 0 | 0 | 0 | 0 | 0 | 0 |
| 品牌管理 `module.ecommerce.brand` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 价格中心 `module.ecommerce.price` | 1/11 | 0 | 1 | 0 | 1 | 0 | 0 | 1 | 1 | 0 | 0 | 0 | 0 | 0 | 0 |
| 库存中心 `module.ecommerce.inventory` | 2/11 | 0 | 1 | 0 | 2 | 0 | 0 | 2 | 2 | 0 | 0 | 0 | 0 | 0 | 0 |
| 供应链 `module.ecommerce.supply` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 购物车 `module.ecommerce.cart` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 订单中心 `module.ecommerce.order` | 7/70 | 0 | 2 | 0 | 7 | 0 | 0 | 7 | 7 | 0 | 0 | 0 | 0 | 0 | 0 |
| 支付中心 `module.ecommerce.payment` | 3/16 | 0 | 1 | 0 | 0 | 0 | 2 | 0 | 0 | 0 | 2 | 0 | 0 | 0 | 0 |
| 履约中心 `module.ecommerce.delivery` | 3/27 | 0 | 1 | 0 | 3 | 0 | 0 | 3 | 3 | 0 | 0 | 0 | 0 | 0 | 0 |
| 售后中心 `module.ecommerce.after-sale` | 3/23 | 0 | 2 | 0 | 1 | 0 | 1 | 1 | 1 | 0 | 1 | 0 | 0 | 0 | 0 |
| 财务结算 `module.ecommerce.settlement` | 1/3 | 0 | 1 | 0 | 1 | 0 | 0 | 1 | 1 | 0 | 0 | 0 | 0 | 0 | 0 |
| 客服中心 `module.ecommerce.support` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 评价中心 `module.ecommerce.review` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 平台治理 `module.ecommerce.governance` | 0/2 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 经营分析 `module.ecommerce.analysis` | 1/3 | 0 | 1 | 0 | 1 | 0 | 0 | 1 | 1 | 1 | 0 | 0 | 0 | 0 | 0 |
| 优惠券 `module.marketing.coupon` | 13/39 | 2 | 2 | 2 | 8 | 2 | 1 | 11 | 8 | 0 | 7 | 2 | 5 | 1 | 5 |
| 红包 `module.marketing.red-packet` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 买赠 `module.marketing.bundle-gift` | 2/2 | 0 | 1 | 0 | 2 | 0 | 0 | 2 | 2 | 0 | 0 | 0 | 0 | 0 | 0 |
| 满减满折 `module.marketing.threshold` | 0/2 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 抽奖 `module.marketing.draw` | 1/17 | 0 | 1 | 0 | 0 | 1 | 0 | 0 | 1 | 0 | 0 | 0 | 0 | 1 | 0 |
| 秒杀 `module.marketing.flash-sale` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 拼团 `module.marketing.group-buy` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 新人专区 `module.marketing.new-users` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 签到 `module.marketing.checkin` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 成长任务 `module.marketing.task` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 邀请裂变 `module.marketing.invite` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 活动资源位 `module.marketing.placement` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 营销预算 `module.marketing.budget` | 0/3 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 活动风控 `module.marketing.risk` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 营销分析 `module.marketing.analysis` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 营销活动中心 `module.marketing.campaign-center` | 1/28 | 0 | 1 | 0 | 1 | 0 | 0 | 1 | 1 | 0 | 0 | 0 | 0 | 0 | 0 |
| 权益中心 `module.marketing.benefit-center` | 0/4 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 活动库存 `module.marketing.campaign-stock` | 0/3 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 搜索词管理 `module.discovery.query-terms` | 0/4 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 查询理解 `module.discovery.query-intent` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 分词与纠错 `module.discovery.spelling` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 同义词 `module.discovery.synonyms` | 0/4 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 召回策略 `module.discovery.retrieval` | 1/2 | 0 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 1 | 1 | 0 | 0 | 0 |
| 粗排精排与重排 `module.discovery.ranking` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 搜索运营 `module.discovery.search-ops` | 3/21 | 0 | 2 | 0 | 2 | 0 | 0 | 2 | 2 | 0 | 1 | 1 | 0 | 0 | 0 |
| 用户画像 `module.discovery.user-profile` | 0/2 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 商品画像 `module.discovery.product-profile` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 个性化推荐 `module.discovery.personalization` | 1/2 | 0 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 1 | 1 | 1 | 0 | 0 | 0 |
| 推荐策略 `module.discovery.scoring` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 冷启动 `module.discovery.cold-start` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 广告主 `module.discovery.advertiser` | 1/1 | 0 | 1 | 0 | 0 | 1 | 0 | 0 | 1 | 0 | 0 | 0 | 0 | 0 | 0 |
| 广告计划 `module.discovery.campaign` | 10/38 | 0 | 1 | 0 | 3 | 3 | 1 | 3 | 6 | 3 | 1 | 0 | 0 | 0 | 0 |
| 广告单元 `module.discovery.ad-group` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 广告创意 `module.discovery.creative` | 1/7 | 0 | 1 | 0 | 0 | 1 | 0 | 0 | 1 | 0 | 0 | 0 | 0 | 0 | 0 |
| 定向投放 `module.discovery.delivery` | 2/6 | 0 | 1 | 0 | 1 | 1 | 0 | 1 | 2 | 1 | 0 | 0 | 0 | 0 | 0 |
| 预算与出价 `module.discovery.budget-bid` | 3/7 | 0 | 1 | 0 | 2 | 0 | 0 | 2 | 2 | 2 | 0 | 0 | 0 | 0 | 0 |
| 广告计费 `module.discovery.billing` | 1/2 | 0 | 1 | 0 | 1 | 0 | 0 | 1 | 1 | 1 | 0 | 0 | 0 | 0 | 0 |
| 归因分析 `module.discovery.attribution` | 1/1 | 0 | 1 | 0 | 1 | 0 | 0 | 1 | 1 | 1 | 0 | 0 | 0 | 0 | 0 |
| 对照实验 `module.discovery.experiment` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 工作台 `module.b-end.workbench` | 0/17 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 组织架构 `module.b-end.organization` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 后台用户管理 `module.b-end.user-management` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 角色与数据权限 `module.b-end.role-permissions` | 1/1 | 0 | 1 | 0 | 1 | 0 | 0 | 1 | 1 | 0 | 0 | 0 | 0 | 0 | 0 |
| 日志审计 `module.b-end.audit` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 列表管理 `module.b-end.list` | 1/1 | 0 | 1 | 0 | 1 | 0 | 0 | 1 | 1 | 0 | 0 | 0 | 0 | 0 | 0 |
| 表单管理 `module.b-end.form` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 详情页面 `module.b-end.detail` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 审核管理 `module.b-end.review` | 0/2 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 工作流 `module.b-end.workflow` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 批量操作 `module.b-end.bulk` | 0/2 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 导入导出 `module.b-end.exchange` | 1/7 | 0 | 1 | 0 | 2 | 0 | 0 | 2 | 2 | 0 | 0 | 0 | 0 | 0 | 0 |
| 任务中心 `module.b-end.task` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 消息中心 `module.b-end.notifications` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 配置中心 `module.b-end.configuration` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 数据看板 `module.b-end.dashboard` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 监控预警 `module.b-end.monitoring` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 首页 `module.c-end.home` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 频道页 `module.c-end.channel` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 搜索页 `module.c-end.search` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 浏览列表 `module.c-end.list` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 商品详情 `module.c-end.product` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 内容互动 `module.c-end.content` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 分享传播 `module.c-end.sharing` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 购物车 `module.c-end.cart` | 1/2 | 0 | 1 | 0 | 1 | 0 | 0 | 1 | 1 | 0 | 0 | 0 | 0 | 0 | 0 |
| 结算页 `module.c-end.checkout` | 1/4 | 0 | 1 | 0 | 1 | 0 | 0 | 1 | 1 | 0 | 0 | 0 | 0 | 0 | 0 |
| 支付结果页 `module.c-end.payment-result` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 个人中心 `module.c-end.profile` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 消费者订单管理 `module.c-end.orders` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 消费者售后 `module.c-end.after-sale` | 1/2 | 0 | 1 | 0 | 1 | 0 | 0 | 1 | 1 | 0 | 0 | 0 | 0 | 0 | 0 |
| 消息通知 `module.c-end.notifications` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 用户反馈 `module.c-end.feedback` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 注册登录 `module.membership.onboarding` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 账户管理 `module.membership.account` | 2/4 | 0 | 1 | 0 | 1 | 0 | 0 | 1 | 1 | 0 | 1 | 1 | 0 | 0 | 0 |
| 身份关联 `module.membership.identity` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 用户标签 `module.membership.tags` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 用户画像 `module.membership.profile` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 用户分群 `module.membership.segments` | 1/2 | 0 | 1 | 0 | 1 | 0 | 0 | 1 | 1 | 0 | 0 | 0 | 0 | 0 | 0 |
| 会员等级 `module.membership.tier` | 0/2 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 付费会员 `module.membership.paid` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 积分体系 `module.membership.points` | 3/21 | 0 | 1 | 0 | 0 | 0 | 2 | 0 | 0 | 0 | 2 | 0 | 0 | 0 | 0 |
| 成长值 `module.membership.growth` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 会员权益 `module.membership.benefit` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 用户生命周期 `module.membership.life` | 0/3 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 用户留存与召回 `module.membership.retention` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| CPS 销售分佣 `module.commercialization.cps` | 1/6 | 0 | 1 | 0 | 1 | 0 | 0 | 1 | 1 | 0 | 0 | 0 | 0 | 0 | 0 |
| CPA 按行动计费 `module.commercialization.cpa` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| CPC 按点击计费 `module.commercialization.cpc` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| CPM 按千次展示计费 `module.commercialization.cpm` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 销售线索 `module.commercialization.lead` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 商机转化 `module.commercialization.opportunity` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 商业化资源位 `module.commercialization.placement` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 商业产品 `module.commercialization.product` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 套餐管理 `module.commercialization.offer` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 订阅服务 `module.commercialization.subscription` | 1/4 | 0 | 1 | 0 | 1 | 0 | 0 | 1 | 1 | 0 | 0 | 0 | 0 | 0 | 0 |
| 佣金管理 `module.commercialization.commission` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 计费管理 `module.commercialization.metering` | 1/4 | 0 | 1 | 0 | 0 | 0 | 1 | 0 | 0 | 0 | 1 | 0 | 0 | 0 | 0 |
| 账单对账 `module.commercialization.statement` | 2/5 | 0 | 1 | 0 | 2 | 0 | 0 | 2 | 2 | 0 | 0 | 0 | 0 | 0 | 0 |
| 收入分析 `module.commercialization.revenue` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 开发者入驻 `module.open-platform.developer` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 应用管理 `module.open-platform.app` | 0/5 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 服务商管理 `module.open-platform.provider` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 接口管理 `module.open-platform.api` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 应用授权 `module.open-platform.authorization` | 1/3 | 0 | 1 | 0 | 0 | 0 | 1 | 0 | 0 | 0 | 1 | 0 | 0 | 0 | 0 |
| 签名认证 `module.open-platform.signature` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 接口限流 `module.open-platform.quota` | 1/1 | 0 | 1 | 0 | 0 | 0 | 1 | 0 | 0 | 0 | 1 | 0 | 0 | 0 | 0 |
| 数据订阅 `module.open-platform.subscription` | 0/2 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| Webhook 事件交付 `module.open-platform.webhook` | 1/5 | 0 | 1 | 0 | 0 | 0 | 1 | 0 | 0 | 0 | 1 | 0 | 0 | 0 | 0 |
| 批量接入 `module.open-platform.bulk` | 1/1 | 0 | 1 | 0 | 0 | 0 | 1 | 0 | 0 | 0 | 1 | 0 | 0 | 0 | 0 |
| 在线调试 `module.open-platform.debug` | 0/3 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 调用日志与监控 `module.open-platform.calls` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 接口版本 `module.open-platform.version` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 生态治理 `module.open-platform.governance` | 0/1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 客户与联系人档案 `module.crm.customers` | 1/8 | 0 | 1 | 0 | 1 | 0 | 0 | 1 | 1 | 0 | 0 | 0 | 0 | 0 | 0 |
| 销售线索与跟进 `module.crm.leads` | 2/14 | 0 | 1 | 0 | 3 | 0 | 0 | 3 | 3 | 2 | 0 | 0 | 0 | 0 | 0 |
| 商机管道与销售分析 `module.crm.pipeline` | 1/7 | 0 | 1 | 0 | 1 | 0 | 0 | 1 | 1 | 1 | 0 | 0 | 0 | 0 | 0 |
| 行为埋点与事件治理 `module.analytics.event-governance` | 1/8 | 0 | 1 | 0 | 0 | 0 | 1 | 0 | 0 | 0 | 1 | 0 | 0 | 0 | 0 |
| 路径漏斗与转化诊断 `module.analytics.funnel` | 2/10 | 0 | 1 | 0 | 1 | 0 | 0 | 1 | 1 | 1 | 0 | 0 | 0 | 0 | 0 |
| 社区内容审核与复核 `module.community.moderation` | 1/12 | 0 | 1 | 0 | 1 | 0 | 0 | 1 | 1 | 0 | 0 | 0 | 0 | 0 | 0 |
| 仓储入库与质检 `module.wms.receiving` | 3/18 | 0 | 2 | 0 | 2 | 0 | 0 | 2 | 2 | 0 | 0 | 0 | 0 | 0 | 0 |
| 采购收货与应付匹配 `module.erp.procure-pay` | 3/18 | 0 | 1 | 0 | 2 | 0 | 0 | 2 | 2 | 0 | 0 | 0 | 0 | 0 | 0 |
| 跨仓调拨与在途跟踪 `module.scm.transfer` | 1/14 | 0 | 1 | 0 | 1 | 0 | 0 | 1 | 1 | 0 | 0 | 0 | 0 | 0 | 0 |
| 供应商准入与资格管理 `module.srm.qualification` | 1/14 | 0 | 1 | 0 | 1 | 0 | 0 | 1 | 1 | 0 | 0 | 0 | 0 | 0 | 0 |
| 费用审批与授权委派 `module.oa.expense-approval` | 1/14 | 0 | 1 | 0 | 1 | 0 | 0 | 1 | 1 | 0 | 0 | 0 | 0 | 0 | 0 |

### 研究包版本

| 项目 | 有来源/全部 | 国内 | 海外 | 开源 | 帮助 | 规则 | API | 产品 | 运营 | 经营 | 研发 | 研究 | 视觉 | 案例 | 实现 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 搜索推荐广告研发参考 `pkg.ai.search-discovery@1` | 5/13 | 0 | 3 | 0 | 2 | 1 | 0 | 2 | 3 | 3 | 2 | 2 | 0 | 0 | 0 |
| 管理列表设计参考 `pkg.design.management-lists@1` | 4/8 | 0 | 1 | 0 | 4 | 0 | 0 | 4 | 4 | 0 | 0 | 0 | 0 | 0 | 0 |
| 商家与店铺领域学习包 `pkg.domain.store@1` | 6/27 | 0 | 2 | 0 | 6 | 0 | 0 | 6 | 6 | 1 | 0 | 0 | 0 | 0 | 0 |
| 广告投放系统 D2 研究知识包 `pkg.module.ad-delivery@2` | 7/28 | 0 | 1 | 0 | 2 | 3 | 0 | 2 | 5 | 2 | 0 | 0 | 0 | 0 | 0 |
| 广告投放系统 D2 研究知识包 `pkg.module.ad-delivery@1` | 7/28 | 0 | 1 | 0 | 2 | 3 | 0 | 2 | 5 | 2 | 0 | 0 | 0 | 0 | 0 |
| 售后中心研究包 `pkg.module.aftersale-center@1` | 2/12 | 0 | 2 | 0 | 1 | 0 | 1 | 1 | 1 | 0 | 1 | 0 | 0 | 0 | 0 |
| 运营工作台与导入页面研究包 `pkg.module.backoffice-patterns@1` | 0/11 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| 营销活动中心设计研究包 `pkg.module.campaign-center@1` | 2/36 | 0 | 1 | 0 | 2 | 0 | 0 | 2 | 2 | 0 | 0 | 0 | 0 | 0 | 0 |
| 电商正逆向协作研究包 `pkg.module.commerce-handoffs@1` | 1/19 | 0 | 1 | 0 | 1 | 0 | 0 | 1 | 1 | 0 | 0 | 0 | 0 | 0 | 0 |
| 商业化计量与结算研究包 `pkg.module.commercial-billing@1` | 2/20 | 0 | 1 | 0 | 1 | 0 | 1 | 1 | 1 | 0 | 1 | 0 | 0 | 0 | 0 |
| 优惠券系统研究包 `pkg.module.coupon-system@1` | 2/14 | 0 | 1 | 0 | 2 | 0 | 0 | 2 | 2 | 0 | 0 | 0 | 0 | 0 | 0 |
| 履约中心研究包 `pkg.module.delivery-center@1` | 2/14 | 0 | 1 | 0 | 2 | 0 | 0 | 2 | 2 | 0 | 0 | 0 | 0 | 0 | 0 |
| 数字交付与逆向结算研究包 `pkg.module.digital-rights@1` | 2/11 | 0 | 2 | 0 | 2 | 0 | 0 | 2 | 2 | 0 | 0 | 0 | 0 | 0 | 0 |
| 搜推广告协作研究包 `pkg.module.discovery-system@2` | 5/20 | 0 | 3 | 0 | 2 | 1 | 0 | 2 | 3 | 3 | 2 | 2 | 0 | 0 | 0 |
| 搜推广告协作研究包 `pkg.module.discovery-system@1` | 5/20 | 0 | 3 | 0 | 2 | 1 | 0 | 2 | 3 | 3 | 2 | 2 | 0 | 0 | 0 |
| 抽奖运营与补偿研究包 `pkg.module.draw-operations@1` | 1/17 | 0 | 1 | 0 | 0 | 1 | 0 | 0 | 1 | 0 | 0 | 0 | 0 | 1 | 0 |
| 库存中心研究包 `pkg.module.inventory-center@1` | 2/11 | 0 | 1 | 0 | 2 | 0 | 0 | 2 | 2 | 0 | 0 | 0 | 0 | 0 | 0 |
| 会员与积分中心 D2 研究知识包 `pkg.module.membership-points@1` | 3/21 | 0 | 1 | 0 | 0 | 0 | 2 | 0 | 0 | 0 | 2 | 0 | 0 | 0 | 0 |
| 订单中心研究包 `pkg.module.order-center@1` | 4/36 | 0 | 1 | 0 | 3 | 0 | 0 | 3 | 3 | 0 | 0 | 0 | 0 | 0 | 0 |
| 订单中心系统建设研究包 `pkg.module.order-system-depth@1` | 8/75 | 0 | 1 | 0 | 7 | 0 | 0 | 7 | 7 | 0 | 0 | 0 | 0 | 0 | 0 |
| 开放平台接入与回执研究包 `pkg.module.partner-integration@1` | 3/17 | 0 | 1 | 0 | 0 | 0 | 3 | 0 | 0 | 0 | 3 | 0 | 0 | 0 | 0 |
| 支付中心研究包 `pkg.module.payment-center@1` | 2/11 | 0 | 1 | 0 | 0 | 0 | 2 | 0 | 0 | 0 | 2 | 0 | 0 | 0 | 0 |
| 价格中心研究包 `pkg.module.price-center@1` | 1/11 | 0 | 1 | 0 | 1 | 0 | 0 | 1 | 1 | 0 | 0 | 0 | 0 | 0 | 0 |
| 商品中心研究包 `pkg.module.product-center@1` | 2/14 | 0 | 1 | 0 | 2 | 0 | 0 | 2 | 2 | 0 | 0 | 0 | 0 | 0 | 0 |
| 搜索运营系统 D2 研究知识包 `pkg.module.search-operations@1` | 3/21 | 0 | 2 | 0 | 2 | 0 | 0 | 2 | 2 | 0 | 1 | 1 | 0 | 0 | 0 |
| 店铺管理研究包 `pkg.module.shop-operations@1` | 6/35 | 0 | 2 | 0 | 6 | 0 | 0 | 6 | 6 | 1 | 0 | 0 | 0 | 0 | 0 |
| 店铺准入与复审模块 `pkg.module.store-admission@1` | 1/12 | 0 | 1 | 0 | 1 | 0 | 0 | 1 | 1 | 0 | 0 | 0 | 0 | 0 | 0 |
| 会员与用户增长研究包 `pkg.module.user-growth@1` | 1/17 | 0 | 1 | 0 | 1 | 0 | 0 | 1 | 1 | 0 | 0 | 0 | 0 | 0 | 0 |
| 多商家店铺建设参考组合 `pkg.solution.marketplace-shop@1` | 3/9 | 0 | 2 | 0 | 3 | 0 | 0 | 3 | 3 | 0 | 0 | 0 | 0 | 0 | 0 |
| 营销抽奖研究包 `pkg.topic.draw@1` | 1/12 | 0 | 1 | 0 | 0 | 1 | 0 | 0 | 1 | 0 | 0 | 0 | 0 | 1 | 0 |
| 开放平台接入与回执研究包 `pkg.module.partner-integration@2` | 4/20 | 0 | 1 | 0 | 0 | 0 | 4 | 0 | 0 | 0 | 4 | 0 | 0 | 0 | 0 |
| 优惠券投放与兑现研究包 `pkg.module.coupon-system@2` | 4/18 | 0 | 1 | 0 | 2 | 0 | 0 | 2 | 2 | 0 | 0 | 0 | 0 | 0 | 0 |
| CRM 销售线索与商机交接研究包 `pkg.module.crm-lead-operations@1` | 3/24 | 0 | 1 | 0 | 4 | 0 | 0 | 4 | 4 | 2 | 0 | 0 | 0 | 0 | 0 |
| 行为事件与转化漏斗研究包 `pkg.module.analytics-funnel@1` | 3/15 | 0 | 2 | 0 | 1 | 0 | 1 | 1 | 1 | 1 | 1 | 0 | 0 | 0 | 0 |
| 社区举报处置与复核研究包 `pkg.module.community-review@1` | 1/12 | 0 | 1 | 0 | 1 | 0 | 0 | 1 | 1 | 0 | 0 | 0 | 0 | 0 | 0 |
| 仓储入库与质检研究包 `pkg.module.wms-inbound@1` | 3/18 | 0 | 2 | 0 | 2 | 0 | 0 | 2 | 2 | 0 | 0 | 0 | 0 | 0 | 0 |
| 采购收货与应付三单匹配研究包 `pkg.module.erp-procure-pay@1` | 3/18 | 0 | 1 | 0 | 2 | 0 | 0 | 2 | 2 | 0 | 0 | 0 | 0 | 0 | 0 |
| 跨仓调拨与在途跟踪研究包 `pkg.module.scm-transfer@1` | 1/14 | 0 | 1 | 0 | 1 | 0 | 0 | 1 | 1 | 0 | 0 | 0 | 0 | 0 | 0 |
| 供应商准入与资格管理研究包 `pkg.module.srm-qualification@1` | 1/14 | 0 | 1 | 0 | 1 | 0 | 0 | 1 | 1 | 0 | 0 | 0 | 0 | 0 | 0 |
| 费用审批与授权委派研究包 `pkg.module.oa-expense-approval@1` | 1/14 | 0 | 1 | 0 | 1 | 0 | 0 | 1 | 1 | 0 | 0 | 0 | 0 | 0 | 0 |
| 优惠券试算、投放与兑现研究包 `pkg.module.coupon-system@3` | 11/29 | 2 | 2 | 2 | 7 | 2 | 1 | 10 | 7 | 0 | 7 | 2 | 5 | 1 | 5 |
