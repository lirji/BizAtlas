# R81 领域复核候选

候选来自 `reference/EXPLORE/R81` 的现有精确版本。每行只提请确认指定陈述。2026-12-04 复查公开页面。许可口径采用来源登记的 `PARAPHRASE_LINK_ONLY`，本材料仅保留项目陈述的释义和官方链接。来源的转载、截图、正文分发和模型发送须各自取得许可。当前状态为待领域复核。 [R81 发行构成](../../../knowledge-data/releases.json) · [R81 来源登记](../../../knowledge-data/sources/registry-81.json) · [复核标准](../../knowledge-standard/08-多来源业务研究.md)

| 场景与精确陈述 | 陈述及适用范围 | 本次见到的依据及定位 | 请领域人员复核 |
| --- | --- | --- | --- |
| 电商品牌运营 · `case.ecommerce.brand-operator-receipts.practice@1 / c3` | Amazon Brand Registry 允许已登记品牌邀请其他人员并分配角色。适用已登记品牌的品牌门户委派。 | 已读访问授权 FAQ。国内抖店品牌到期的 `c2` 当前只取到入口，旧单规则待追证。 [Amazon](https://sell.amazon.com/brand-registry) · [抖店](https://school.jinritemai.com/doudian/web/articlev0/aJhHRKcMbR97) | 核对权利人、品牌管理员和代理的角色边界，提供旧单履约及授权到期的新售处置凭证。 |
| 店铺管理 · `case.retail.store-transfer.sources@1 / c3` | Shopify POS Pro 门店人员持库存及调拨权限可办理发运或收货，后台创建调拨。 | 已读 Requirements、Considerations、Receive incoming transfers。 [Shopify POS](https://help.shopify.com/en/manual/sell-in-person/shopify-pos/inventory-management/fulfilling-and-receiving-transfers) | 核对部分到货、可售量释放、盘盈亏和撤回各自的权威状态，区分普通与快速调拨。 |
| 订单 · `scn.order.accept-b2b-quotation@1 / c2` | Shopify B2B 草稿关联公司地点，可选填采购单号，受所选交易路径的付款条件约束。 | 已读草稿的即时收款、发票及账期三节。 [Shopify B2B](https://help.shopify.com/en/manual/b2b/checkout-and-orders/draft-orders) | 确认采购单号是定位字段还是唯一键。检查报价失效、地点变更及同单重复转订单。 |
| 售后 · `scn.payment.partial-refund@1 / c2` | Stripe 对成功扣款支持全额或按最小货币单位指定金额的部分退款。 | 已读退款 API、部分退款及需要补充资料的路径。 [Stripe refunds](https://docs.stripe.com/refunds) | 核对累计金额、退款处理中/失败、原支付方式和退款凭证。结算与售后状态按商家契约确认。 |
| 优惠券 · `case.coupon.product-stacking-observation@1 / c3` | Shopify 依次计商品、订单和配送折扣，支持范围受折扣配置与套餐约束。 | 已读 Discount application order 和同商品规则。国内 `c2` 原文核对待补。 [Shopify](https://help.shopify.com/en/manual/discounts/discount-combinations) · [有赞](https://help.youzan.com/displaylist/detail_4_4-2-68355) | 核对适用行、调整后小计、资金归属及部分退款后的退券规则。 |
| 抽奖 · `case.draw.prize-inventory-risk@1 / c2` | R81 登记有赞幸运大抽奖的库存预警、补货限制和参与条件。 | 页面可定位至教程，未取得足以确认百分百中奖及风控细节的正文。定位为活动列表与常见问题。 [有赞](https://help.youzan.com/displaylist/detail_4_4-2-939) | 补活动版本、库存耗尽、重复抽取、中奖承诺与发放失败的具体回执。当前先追证。 |
| 会员权益 · `case.points.refund-kind-and-expiry@1 / c2` | R81 登记积分抵现、兑换、获赠扣回三类按不同规则处理退回及有效期。 | 已定位退款后积分有效期条目，三个分支的现行原文未取得。 [有赞](https://help.youzan.com/displaylist/detail_5_5-1-267267) | 补原账本、活动期限、已消费赠分及部分退款的反例，标清平台配置。当前先追证。 |
| 开放平台 · `case.open-platform.signature-operator-receipts.practice@1 / c3` | Stripe 允许滚动轮换端点签署密钥，业务处理还需独立去重。 | 已读 Roll endpoint signing secrets periodically 和 Handle duplicate events。 [Stripe webhooks](https://docs.stripe.com/webhooks) | 确认端点、事件 ID 与业务对象键的边界，补换代窗口、迟到事件和重复入账回执。 |

首批优先复核部分退款和优惠叠加。店铺调拨与 B2B 订单进入后续批次。品牌委派可复核 Amazon 条款，抖店旧单规则沿原口径补证。抽奖和权益先由熟悉产品的人员补原文和业务回执，再进入 E2 签收。

| 候选场景 | R81 精确知识入口 | 仓库陈述 |
| --- | --- | --- |
| 店铺调拨 | [打开 R81 卡片](http://127.0.0.1:15173/knowledge/case.retail.store-transfer.sources/1?workspace=reference&release=81) | [c3 所在批次](../../../knowledge-data/chain-retail-store-transfer/batch.json#L36) |
| B2B 订单 | [打开 R81 卡片](http://127.0.0.1:15173/knowledge/scn.order.accept-b2b-quotation/1?workspace=reference&release=81) | [c2 所在批次](../../../knowledge-data/commerce-order-depth/batch.json#L62) |
| 部分退款 | [打开 R81 卡片](http://127.0.0.1:15173/knowledge/scn.payment.partial-refund/1?workspace=reference&release=81) | [c2 所在批次](../../../knowledge-data/ecommerce-foundation/batch.json#L1682) |
| 优惠叠加 | [打开 R81 卡片](http://127.0.0.1:15173/knowledge/case.coupon.product-stacking-observation/1?workspace=reference&release=81) | [c3 所在批次](../../../knowledge-data/coupon-multi-source/batch.json#L8) |
| 品牌委派 | [打开 R81 卡片](http://127.0.0.1:15173/knowledge/case.ecommerce.brand-operator-receipts.practice/1?workspace=reference&release=81) | [c3 所在批次](../../../knowledge-data/ecommerce-topic-closure/batch.json#L92) |
| 抽奖风控 | [打开 R81 卡片](http://127.0.0.1:15173/knowledge/case.draw.prize-inventory-risk/1?workspace=reference&release=81) | [c2 所在批次](../../../knowledge-data/marketing-growth-topic-closure/batch.json#L516) |
| 积分权益 | [打开 R81 卡片](http://127.0.0.1:15173/knowledge/case.points.refund-kind-and-expiry/1?workspace=reference&release=81) | [c2 所在批次](../../../knowledge-data/membership-topic-closure/batch.json#L925) |
| 签名轮换 | [打开 R81 卡片](http://127.0.0.1:15173/knowledge/case.open-platform.signature-operator-receipts.practice/1?workspace=reference&release=81) | [c3 所在批次](../../../knowledge-data/open-platform-topic-closure/batch.json#L92) |

## 部分退款 `scn.payment.partial-refund@1`

**提交并确认部分退款。** 商户不同渠道的支付和退款处理参考。预授权、分账时点及结算日期按实际契约校对。

- 触发为一条订单行确认部分可退并提交渠道。
- 校对实付、已退和处理中余额，登记不可变退款申请，调用服务，按渠道回执走待确认和到账，记录外部引用。
- 用户可查看真实退款进度。同一退款请求复用原回执。此为项目 `c1` 设计建议，E0。
- 项目 `c2` 记录 Stripe 支持成功支付后退回全部或部分款项，当前 E1。一般渠道退款的状态、退款分摊、退券和库存处置仍要单独判断。 [R81 正文](http://127.0.0.1:15173/knowledge/scn.payment.partial-refund/1?workspace=reference&release=81) · [完整卡片源文](../../../knowledge-data/ecommerce-foundation/batch.json#L1682)

2026-12-04 实读 Stripe `Create a refund` 的金额字段和多次部分退款条件，以及 `Refund destinations`、`Handle failed refunds`。成功扣款的部分退款金额使用币种的最小单位，上限为该扣款的剩余未退金额。款项原路退回，支付方式和渠道余额会影响待处理或失败路径。渠道退款 ID 和状态可供对账。来源沿 `src.stripe.refunds` 登记，仅释义和链接。 [Stripe 退款 API](https://docs.stripe.com/api/refunds/create#refund_create-amount) · [Stripe 退款去向及失败](https://docs.stripe.com/refunds#failed-refunds)

请复核人确认原支付、累计已退、处理中占额和同键重试的可退余额算法，说明渠道终态和商家售后关单的对应关系。构拟反例为同单实付 100 元、已成功退 40 元、另有 30 元处理中，此时新申请 40 元。请附渠道契约与商家占额规则，分别判断支付退款、优惠分摊或退券、退入库存和售后状态四个动作的触发条件。

## 优惠叠加 `case.coupon.product-stacking-observation@1`

**有赞与 Shopify 的优惠组合条件对照。** 适用于具有购物车试算、券活动和独立发布渠道的零售系统。各平台、商家套餐、活动版本、计价、资金约定和权限按真实配置核对。

- 有赞公开说明适用于指定微商城线上端与有赞连锁线上网店。Shopify 公开说明按店铺资格、终端及折扣类型显示可用组合。
- 有赞的适用款额可分别校验允许叠加的券。Shopify 商品级折扣先改商品金额，订单级优惠再看更新后的小计。互斥时按 Shopify 的已声明选择规则处理。
- 两组观察是具名产品行为。套餐资格、同款商品、税、支付下限和商家出资需要分别查当期规则。
- 项目 `c1` 为活动勾选、计价基数和优惠类别进入审批的设计建议，E0。`c2` 为有赞线上终端及适用金额的产品陈述，E1，本次取到公开页面入口，仍待实读正文。`c3` 为 Shopify 优惠顺序与同商品套餐条件的产品陈述，E1，进入首批领域复核。 [R81 正文](http://127.0.0.1:15173/knowledge/case.coupon.product-stacking-observation/1?workspace=reference&release=81) · [完整卡片源文](../../../knowledge-data/coupon-multi-source/batch.json#L8)

2026-12-04 实读 Shopify `Discount application order`、`Multiple discounts on the same item` 和 `Best discount selection`。支持的组合按商品、订单、配送顺序计算，订单折扣使用商品折扣后的金额。同一行叠加多个商品级折扣具备 Shopify Plus 配置条件，互斥优惠会按购物车的较优选择规则处理。来源 `src.shopify.discount-combinations` 与 `src.youzan.coupon-combinations` 仅释义和链接。 [Shopify 组合与计算顺序](https://help.shopify.com/en/manual/discounts/discount-combinations#discount-application-order) · [有赞叠加说明](https://help.youzan.com/displaylist/detail_4_4-2-68355)

请复核人按实际终端、套餐和优惠版本确认适用行、阈值计算阶段、互斥优先级、计价舍入、资金和预算归属、行级分摊及部分退款后的退券规则。构拟反例为商品 A 120 元和不参与的商品 B 80 元，A 已减 30 元，下一张券为适用行满 100 减 20。请给出门槛取值、是否可用、拒绝原因，以及随后 A 部分退款时的资金回执。可沿关联规则复算。 [门槛口径 `rule.coupon.threshold-basis@1`](http://127.0.0.1:15173/knowledge/rule.coupon.threshold-basis/1?workspace=reference&release=81)

## 签收入口

1. 具名评审人可从上表进入日常 R81 知识详情。使用独立预演环境时沿相同的精确卡片路径。冻结复核记录中的卡片、涉及的关系或包版本，以及来源版本或获取日期。
2. 由和作者分离的具名领域人员打开公开原文，逐项记录 `支持 / 补证 / 不适用 / 驳回`、适用业务、例外、实读定位、许可与复核日期。资金、权限及状态规则至少补一个能改变决定的反例。涉及企业材料只登记已获授权的独立凭证定位。
3. 内容负责人在隔离 V2 知识管理按精确版本起草并送审。取得真实 `reviewId` 后，将 `/manage/review/{reviewId}` 发给独立领域审核人。此表的八个入口为 R81 知识查证，正式工单链接随具名送审回执生成。 [隔离治理操作](LOCAL_RUNTIME.md#正式卡片复核发行与撤回)

首批可直接按下表录入证据定位。每条决定关联实际的 `reviewId` 和快照版本。构拟样例只用来问清边界，E2 签收须附独立复核人确实审过的原文和业务凭证。

| 录入的精确陈述 | 记录适用条件及反例 | 当前可核线索 |
| --- | --- | --- |
| `scn.payment.partial-refund@1#c2` | 登记支付渠道、地区、币种、支付状态、单次和累计可退条件。核对同时有已退与处理中金额时，新申请是否仍在可退上限内。 | `src.stripe.refunds` 的退款状态和余额约束。附商家对账回执定位，不附客户或真实交易标识。 [Stripe 部分退款](https://docs.stripe.com/refunds#issue-refunds) |
| `case.coupon.product-stacking-observation@1#c3` | 登记平台套餐、结账终端、两种折扣类别与活动版本。核对不适用行、先应用的商品折扣及随后订单优惠的基数。 | `src.shopify.discount-combinations` 的顺序及同品项叠加。附试算和分摊回执定位。 [Shopify 官方折扣组合](https://help.shopify.com/en/manual/discounts/discount-combinations) |
| `case.coupon.product-stacking-observation@1#c2` | 单独记录有赞商品范围、券种、终端和配置开关。核对同样购物车在支持与不支持该叠加配置时的两个结果。 | `src.youzan.coupon-combinations` 的适用范围和门槛段落。待补可独立核对的规则版本及回执。 |

| 复核人及领域 | 卡片、陈述及关系或包 | 决定及原因 | 证据位置、许可、条件及反例 | 日期与回执 |
| --- | --- | --- | --- | --- |
| 待填写 | 待填写 | 待填写 | 待填写 | 待填写 |
