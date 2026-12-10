# V1.0 多来源业务研究专项

## 当前知识研究

- R81 三个独立知识批次已进入探索发行。 [PLM 工程变更与生产交接](plm-engineering-change.md) · [EAM 维修交接与复机](eam-maintenance-handoff.md) · [AI 应用平台发布与运行](ai-application-platform.md)
- R82 已编排三个候选场景。 [景区分时库存、改签与逐票核销](travel-attraction-admission.md) · [考勤更正与薪资期次回执](hrm-attendance-correction.md) · [实物部分退货和分笔退款](commerce-partial-return-refund.md)
- 两项后续场景已有独立实读、岗位任务和构拟验收。 [项目依赖与里程碑](project-milestone-dependencies.md) · [搜索零结果分诊](discovery-zero-result-triage.md)

## 全发行来源审计

以本地已上线的探索发行 29 为基线，逐项联结卡片、陈述、关系、发布目录、业务领域、系统模块和研究包版本。计数按发行的有效精确版本，不把历史卡片、未用候选来源和传递依赖当成直接覆盖。包维度只统计包自身成员。 [覆盖矩阵](release-29.md) · [陈述级明细](release-29.json)

- 625 张卡片中 82 张有直接 E1 支持，543 张只有 E0。141 个系统模块中 87 个没有直接支持的卡片。所有 74 条原登记都标记为公开官方资料，未登记国内产品或固定源码实现。原有 3 张原创图另计。
- 74 条登记对应 72 个去重 URL。Shopify 占 35 个 URL，支持 38 条独立陈述。Stripe 的支付状态与退款各有两个标识共享同一 URL，保持历史引用并按 URL 去重。Shopify B2B Catalogs 和 Discourse Post Flags 在当前有效陈述与关系中未直接引用。
- 联网探测共 70 个直接响应，2 个返回 403。McDonald’s 的活动规则通过公开网页复读得到正文，属于 2025 年已经结束的活动。Algolia 同样可经公开页面取得正文，自动探测通道依然受限。记录是探测结果，网页可用性和原文有效性仍需随版本复核。
- 属于研究假设、路线候选或模拟演练的内容按 E0 计。系统未保存历史逐卡作者方式，无法统计仅由模型产生的数量。结构覆盖全量，语义复核完成优惠券试点及重点系统抽查，其他陈述的逐条对照仍待开展。

### 有影响的语义复核

| 精确条目 | 原文支持范围 | 处理 |
| --- | --- | --- |
| `rule.coupon.stacking@1#c2` | 原来源支持 Shopify 买赠能力的具名观察。它仅覆盖卡片所述规则体系中的一种实例 | 沿用精确历史，以试点规则与对照说明补不同基数、组合与限制。 |
| `fn.coupon.apply@1#c2` | Shopify 组合说明支持按商品、订单和配送分类配置，且同一行、店铺资格和终端有条件 | 发布试算保留测试边界、可解释原因和价格修订。 |
| `scn.coupon.pending-payment@1#c2`、`case.coupon.shopify-use-hold@1#c2` | FAQ 讨论提交后占用、明确拒付、结账未完成及替换码的具名情形 | 严格区分未支付取消、未决状态和已支付后的退款。经手产品实现各自取证。 |
| `rule.coupon.claim-window@1#c2`、`scn.coupon.stop-issuance@1#c2` | 公开后台支持分群与市场条件、停用折扣。已领实例是否继续兑现需实际方案和政策 | 保留历史与既有不确定性，加入渠道挂载和买家端观察。 |

### 其他重点系统抽查

| 范围和精确条目 | 核对结果 |
| --- | --- |
| 店铺 · `cap.shop.profile@1#c2` | 帮助按商家法律主体和店铺联系信息分别配置，客户可见字段依用途。 [Shopify 店铺资料](https://help.shopify.com/en/manual/your-account/manage-orgs-and-stores/manage-store-details) |
| 订单 · `model.order.commitment@1#c2` | 订单、支付、履约及退货状态确为不同维度。退货汇总会反映当前重要待办，不能推定为各退货单状态。 [Shopify 订单状态](https://help.shopify.com/en/manual/fulfillment/managing-orders/order-status) |
| 广告 · `cap.ads.budget-vs-billed-cost@1#c2` | 公开说明的日限额和月限额适用于多数计划，按转化付费等模式有例外。 [Google Ads 支出限额](https://support.google.com/google-ads/answer/10486637) |
| 积分 · `rule.points.expiry-and-holds@1#c2` | 核对已配置到期策略下的时间批次、优先消耗和到期事件。没有证据概括其他产品的到期机制。 [Square 积分管理](https://developer.squareup.com/docs/loyalty-api/loyalty-points#expiring-points) |
| CRM · `case.crm.hubspot-lead-workspace@1#c3` | 当前标题改为 `Default pipeline stages`，五个默认线索阶段仍可确认。队列保留定位调整，管理资格按公开套餐范围。 [HubSpot 默认阶段](https://knowledge.hubspot.com/object-settings/set-up-and-customize-pipelines#default-pipeline-stages) |
| 数据分析 · `rule.analytics.ordered-closed-funnel@1#c2` | 明确开放和闭合的入口差异，按事件顺序，报告窗只取首次符合序列。 [GA4 漏斗开关](https://support.google.com/analytics/answer/9327974) |
| 开放平台 · `scn.integration.duplicate-delivery@1#c2` | 文档明确同一主题及同一资源的不同主题无顺序保证，并建议回查。支持该平台，其他交付方式独立验收。 [Shopify Webhook 行为](https://shopify.dev/docs/apps/build/webhooks#what-to-expect) |
| ERP · `cap.erp.invoice-three-way-match@1#c2` | 核对采购价格与收货数量，容差与法人、供应商和策略设置绑定。 [Dynamics 365 发票匹配](https://learn.microsoft.com/en-us/dynamics365/finance/accounts-payable/accounts-payable-invoice-matching#three-way-matching) |
| 搜索 · `fn.search.query-replay@1#c2` | 原地址的公开页面展示同义、词典和容错数据。脚本仍记录本地通道 403，未据此把文章判为失效。 [Algolia 查询替代视图](https://support.algolia.com/hc/en-us/articles/37652380644625-How-to-use-the-Query-Alternatives-view-in-the-Algolia-Dashboard) |

## 优惠券多来源试点

研究范围是组合优惠、直播投放及结账失败反馈。观察在 2026 年 12 月 1 日完成。京麦部分采用公开 PDF 的页面与章标题，有赞和 Shopify 采用公开操作说明。mall、mall-admin-web 与 Saleor 使用固定源代码提交。窗口、套餐、资金安排和法域依材料分别解释。

| 来源及定位 | 读到了什么 | 适用条件或限制 |
| --- | --- | --- |
| [有赞优惠券叠加说明](https://help.youzan.com/displaylist/detail_4_4-2-68355) 第 2 至 5 节，[配置教程](https://help.youzan.com/displaylist/detail_53_53-2-276162) 编辑基础信息 | 适用商品、门槛条件、金额或件数、买家同享和不参与类型 | 按适用线上端与券类型判断。产品设置和结算税运等待实际试单。 |
| [京麦麦直播标准版操作手册](https://cloudmarket-product.s3.cn-north-1.jdcloud-oss.com/market/object/46cac9adf256e91b4269d9591308486f20230613112241660.pdf#page=17) 页 17–20 | 观察到创建店铺券或商品券，再在活动查看取配置标识，直播购物袋或操控台选择投放 | 适用手册示例服务及授权店铺，具体菜单和版本需账号核实。公开图像仅回链。 |
| [Shopify 组合说明](https://help.shopify.com/en/manual/discounts/discount-combinations) 组合支持和商家排查，[优惠 FAQ](https://help.shopify.com/en/manual/discounts/discounts-faq) 次数占用 | 折扣类别、计价次序、组合筛选和测试方法，提交与支付失败的占用变化 | 市场、店铺资格、结账扩展和同商品限制均有条件，不能从组合设置推出资金结算政策。 |
| [mall 管理端路由](https://github.com/macrozheng/mall-admin-web/blob/81fc17e5a19f452bd854b106a9d59fa1ed5c7eac/src/router/index.ts#L191-L257) 与 [领取历史](https://github.com/macrozheng/mall-admin-web/blob/81fc17e5a19f452bd854b106a9d59fa1ed5c7eac/src/views/sms/coupon/history.vue#L169-L220) | 券列表、编辑、领取记录路由，两项历史筛选和精确订单关联 | 固定提交 `81fc17e5a19f452bd854b106a9d59fa1ed5c7eac`，Apache-2.0。所读页面源码可作为流程证据，实际页面授权组合未运行核对。 |
| [mall API](https://github.com/macrozheng/mall/blob/dcaa93b3150352e5044708d7211b5bed0af4509f/mall-admin/src/main/java/com/macro/mall/controller/SmsCouponController.java#L21-L81)、[试算服务](https://github.com/macrozheng/mall/blob/dcaa93b3150352e5044708d7211b5bed0af4509f/mall-portal/src/main/java/com/macro/mall/portal/service/impl/UmsMemberCouponServiceImpl.java#L115-L168)、[DDL](https://github.com/macrozheng/mall/blob/dcaa93b3150352e5044708d7211b5bed0af4509f/document/sql/mall.sql#L1779-L1870)、[超时任务](https://github.com/macrozheng/mall/blob/dcaa93b3150352e5044708d7211b5bed0af4509f/mall-portal/src/main/java/com/macro/mall/portal/component/OrderTimeOutCancelTask.java)、[取消服务](https://github.com/macrozheng/mall/blob/dcaa93b3150352e5044708d7211b5bed0af4509f/mall-portal/src/main/java/com/macro/mall/portal/service/impl/OmsPortalOrderServiceImpl.java#L268-L322) | 券模板及领取状态、按适用范围查询购物车券、未付款超时后恢复券状态 | 固定提交 `dcaa93b3150352e5044708d7211b5bed0af4509f`，Apache-2.0。业务通过条件不用于推断并发、舍入或已付款回补。 |
| [Saleor 优惠说明](https://docs.saleor.io/developer/discounts/promotions#order-promotion-and-voucher)、[固定测试](https://github.com/saleor/saleor/blob/d2f08adcb5a3ab90d29ca2b7a4ea35bcadcc2947/saleor/graphql/checkout/tests/mutations/test_checkout_add_promo_code.py#L582-L605)、[API 3.23.43](https://docs.saleor.io/api-reference/discounts/enums/promo-code-rejection-reason) 及 [PR #19749](https://github.com/saleor/saleor/pull/19749) | 目录促销与订单促销不同，测试断言原订单优惠被券码替换。已合并的 PR 记录细化拒绝项的设计动机 | 固定提交 `d2f08adcb5a3ab90d29ca2b7a4ea35bcadcc2947`，BSD-3-Clause。外部测试已阅读。开放 API 与固定提交分别记录，部署能力随版本、频道和扩展变化。 |
| [Baymard 可用性研究](https://baymard.com/research-articles/checkout-flow-average-form-fields#3-hide-coupon-code-35-dont) 的收银观察，[应用动作与反馈](https://baymard.com/research-articles/checkout-usability-apply-buttons#the-exceptions-when-apply-could-be-used) | 一次公开受试场景中，顾客看到券码字段后离开结账去找券。反馈应说明价格或可用性变化 | 第三方研究仅支持已观察行为和设计待验证假设。完整付费指南和授权图片未提取。 |

### 对比如何改变 BizAtlas 的设计

| 问题 | 产品或实现差异 | BizAtlas 收敛方案和验收 |
| --- | --- | --- |
| 同享按哪一步价格 | 有赞示例按每张券的适用商品金额单独查门槛。Shopify 商品折扣先改订单小计，Saleor 区分目录促销与订单促销 | 试算保留适用行、优惠前和优惠后金额、币种、规则版本。用 99.99、100.00 和叠加后 90.00 走边界验收。 |
| 哪个菜单能查到问题 | 京麦创建与直播挂载分跨后台入口。Shopify 在折扣列表按组合类别筛选。mall 从券列表进入领取记录并查使用状态与订单号 | 创建、挂载和买家端可用性都要有回执。在营销中心增加组合试算，使用记录的订单查询与现有核销台复用。 |
| 哪些失败可给用户下一步 | mall 的试算区分适用列表和不适用列表。Saleor 对若干可恢复情形提供结构化原因，Baymard 观察提醒金额变化要可见 | 在运营台展示明确资格原因。买家端把价格变动、排除商品、操作可恢复性与重试分开显示。权限不明的内部原因保留供运营核查。 |
| 未支付取消与已支付退款如何区分 | mall 所读实现只确认超时未付款恢复分支。Shopify FAQ 区分未完成结账和明确失败 | 将支付未决、取消与已付款退款建为独立验证任务。未取得券金额分摊凭证时保留财务追证。 |

运营复盘先问这次优惠是为了成交、提高客单价，还是引导次购。渠道领取和结账使用分别量化，优惠成本仍按现有 `metric.coupon.cost-utilization@1` 中的净实耗口径核对。用同一观察窗比较足够成熟的支付订单和退款完成结果，记录同时发生的价格或渠道变化。该轮未取得具名商家的对照交易或毛利数据，转化增量仍待实际验证。

试点入库 11 张候选卡，另给 3 张旧卡补可操作的解读。增加组合试算功能、营销运营菜单与步进原型、两个运营场景、构拟验收、公开产品案例和原创金额图。旧版本、授权及正式核验继续使用现有流程。新研究包是 `pkg.module.coupon-system@3`。 [标准化批次](../../../../knowledge-data/coupon-multi-source/README.md) · [发行 30 覆盖](release-30.md)

### 接下来的实际取证

| 优先 | 系统 | 已知空白和下一次取证 |
| --- | --- | --- |
| P0 | 优惠券 | 抖音公开页面本次只取到标题壳。京麦后台最新菜单、资金共担、跨日退款与券渠道增量需按材料许可及业务凭证核对。 |
| P0 | 店铺中心、订单中心 | 从京麦公开手册、Shopify、固定 mall 源码开始，围绕商家岗位的菜单、状态回执和跨渠道售后对照。 |
| P0 | 广告投放、会员积分 | 增加国内广告计量及经营案例，比较归因噪声和预算异常。会员积分需要不同商业模式的过期、撤奖、客服与真实账单。 |
| P1 | CRM、数据分析、开放平台 | 各补一项国内产品或公开实现。围绕线索责任、指标口径、失败原因及接入验收落到陈述和页面。 |
| P1 | ERP 及供应链 | 从 Odoo、ERPNext 等固定版本代码寻找采购、入库、应付和调拨的实际回执及字段。来源不同的计价方式并列追证。 |

本轮 MySQL 清单和 Java HTTP 同步到发行 30。对 636 个精确版本完成正文、关系和显示资产的 API 核对。14 张新增或深化卡在窄屏逐页打开，桌面走查营销菜单、试算的两步操作、许可内原图、构拟对照表、外部定位和 @3 研究包。旧发行 29 仍可按原范围读取。已在现有建设工作台登记优惠券、店铺与广告三批共六项后续任务。

复查工作和后续任务沿用 [V1.0 建设任务池](../DELIVERY_PLAN.md)。证据等级、图片授权和 AI 可用范围见 [多来源业务研究标准](../../../knowledge-standard/08-多来源业务研究.md)。
