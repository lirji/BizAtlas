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

1. 在日常知识入口打开 R81，按卡片 ID 复查精确版本及指定陈述。也可直接在对应批次 `batch.json` 的 `cards[].claims[]` 核对原始陈述。冻结复核记录中的卡片、涉及的关系或包版本，以及来源版本或获取日期。
2. 由和作者分离的具名领域人员打开公开原文，逐项记录 `支持 / 补证 / 不适用 / 驳回`、适用业务、例外、实读定位、许可与复核日期。资金、权限及状态规则至少补一个能改变决定的反例。涉及企业材料只登记已获授权的独立凭证定位。
3. 内容负责人将待修改的陈述和规则转回草稿。符合正式用例时走隔离送审、领域复核及发行流程。保留签收与失败回执，再按 E2 治理规则更新证据等级和用途。

| 复核人及领域 | 卡片、陈述及关系或包 | 决定及原因 | 证据位置、许可、条件及反例 | 日期与回执 |
| --- | --- | --- | --- | --- |
| 待填写 | 待填写 | 待填写 | 待填写 | 待填写 |
