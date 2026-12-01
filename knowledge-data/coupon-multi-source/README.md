# 优惠券组合、渠道和结账证据

围绕组合试算、直播挂券和客户失败反馈复查已存在的优惠券知识。结论分开记录平台实践、代码观察和 BizAtlas 研究候选。

## 有赞与 Shopify 的优惠组合条件对照 · **case.coupon.product-stacking-observation@1**

同为多优惠结账，操作端要配置的对象及担当的金额口径不同。将活动勾选、计价基数和优惠类别完整带进审批。

有赞公开说明适用于指定微商城线上端与有赞连锁线上网店。Shopify 公开说明按店铺资格、终端及折扣类型显示可用组合。

有赞的适用款额可分别校验允许叠加的券。Shopify 商品级折扣先改商品金额，订单级优惠再看更新后的小计。互斥时按 Shopify 的已声明选择规则处理。

两组观察是具名产品行为。套餐资格、同款商品、税、支付下限和商家出资需要分别查当期规则。

有赞该说明的满减券或兑换券可在已启用叠加时，分别按各自适用商品金额判门槛。文档所述连锁线上场景有终端限制。 [优惠券叠加使用说明](https://help.youzan.com/displaylist/detail_4_4-2-68355)

Shopify 对支持的组合先计商品折扣，再基于调整后的小计计订单折扣，随后计配送折扣。部分同商品组合有套餐条件。 [Combining discounts](https://help.shopify.com/en/manual/discounts/discount-combinations)

## 试算发现同一张券在不同口径下失效 · **scn.coupon.preview-threshold-drift@1**

发布前用同一购物车对比预期与候选规则，找出基数、时点和拒绝原因的变化。

营销人员准备让促销价和门槛券同场生效。购物车内有参与和不参与商品，发布申请要求复核最小支付与让利。

用显式货品范围生成同一份样例，分别按优惠前适用金额和优惠后小计试算。核对券阈值、支付金额和分摊后再确认。购物车数量或活动版本变化就重新获取快照。

留下每次试算的规则版本和结果。若端侧反馈不同，运营能确认是优惠基数、渠道、购物车变化还是超期。

## 优惠门槛按适用行和计价阶段分别核对 · **rule.coupon.threshold-basis@1**

一项优惠的金额阈值、适用集合、计价阶段与付款保护独立配置并进入解释结果。

存在多个优惠，且适用商品或先前优惠可能改变参与金额。先固定账单版本、计量币种、商品资格和活动版本。

仅汇总该券适用行，依配置取优惠前金额或指定阶段的小计。先判金额阈值，再确定相容性、可扣金额、资金和最小支付。含税、含运费、计价舍入及首尾时点另记。采用最小货币单位或等价精确十进制。

构拟商品 A 120 元、B 80 元，B 不适用。先给 A 减 30 元后，A 的金额变成 90 元。满 100 减 20 的券在优惠前口径通过，在优惠后口径不通过。全单合计不能替代 A 的金额。

有赞文档把券的适用商品金额作为该券的门槛判断基础。 [优惠券叠加使用说明](https://help.youzan.com/displaylist/detail_4_4-2-68355)

所读 mall 实现区分全场、指定分类和指定商品，并按这些范围形成各自的门槛检查输入。 [mall 结账可用优惠券服务](https://github.com/macrozheng/mall/blob/dcaa93b3150352e5044708d7211b5bed0af4509f/mall-portal/src/main/java/com/macro/mall/portal/service/impl/UmsMemberCouponServiceImpl.java#L115-L168)

## 预览组合优惠与拒绝依据 · **fn.coupon.preview-combinations@1**

向运营返回不同规则修订的基数、参与商品、优惠金额和未命中原因，便于发布前交叉验证。

输入活动修订、市场渠道、商品与数量、消费者资格、该次价格快照，以及可选择的券集合。

单独运行资格和基数计算，再根据显式矩阵求可组合候选。列出基数变化、拒绝理由、未配置项和相对上版差额。试算不预占券，也不改动发布状态。

生成带到期时间的试算回执。正式发布重查活动和价格版本，端侧付款以当次权威报价为准。

## 适用金额边界及试算无副作用验收 · **check.coupon.threshold-preview-invariants@1**

用临界额、排除商品和变更后的购物车验证每次试算能说明变化。

构拟券门槛 100 元，商品 A 是适用款，商品 B 不适用。按币种保存金额。分别准备适用金额 99.99、100.00 和先减 30 的样例。

切换门槛基数，验证 A 恰好达到门槛的分支。加入高价 B 不改变 A 的资格。重复提交试算，再修改活动或购物车并尝试沿用旧回执。

拒绝与通过必须分别可解释。重复试算不改变券历史与预算余额。改量、调价或版本改变后需重新试算。

## 优惠组合发布前试算台 · **ux.coupon.combination-preview@1**

把规则版本、适用商品、计价基数和拒绝原因放在同一审阅任务。

在投放与审核前核对购物车、优惠门槛及最小支付。

营销中心 / 优惠券 / 组合试算

左侧维护构拟购物车与地区渠道，右侧对照两种基数和各活动结果，底部保留试算回执与审批跳转。

购物车及适用行用于复盘参与项、排除项和商品数量。规则修订与基数用于挂接当次叠加输入。计算结果及拒绝理由用于区分活动互斥、门槛未满足和结果过期。按状态及主单标识筛选，订单和回执可回链。

生成组合试算前核对选好渠道、样例货品、活动修订，完成后显示优惠、差额和待核项。复核边界记录前核对有可见的精确试算凭证，完成后输出可交审核的逐项判定。

购物车或规则已变化时展示旧结果过期，恢复方式为重新输入并生成回执。最小支付未配置时限制确认并提示责任，恢复方式为向交易和资金负责人追证。

运营只检视权限内的活动及模拟输入。批准与改价权限通过对应角色另行核对。

有赞文档展示了适用商品、用券场景、金额或件数门槛以及优惠内容等配置项。 [优惠券使用教程](https://help.youzan.com/displaylist/detail_53_53-2-276162)

Shopify 文档记录后台按组合类别筛选，也建议用测试订单或支付前的结账核对限制。 [Combining discounts](https://help.shopify.com/en/manual/discounts/discount-combinations)

## 京麦数字人直播专享券的创建与挂载观察 · **case.coupon.jingmai-live-channel@1**

把券活动创建、直播间挂载与用户侧可领分成独立的验证步骤。

京麦麦数字人直播标准版公开操作手册中的活动配置流程。该样例以手册所涉服务和店铺授权为范围。

手册先展示商家后台创建直播适用的店铺券或商品券，读取活动配置标识，再从直播购物袋或直播操控台配置，且公开了按不同投放入口操作的示意。

手册没有提供直播实测的核销增量、客户同享限制或多渠道出资口径。生产门槛、角色、菜单名称和实际到手价需核验。

京麦公开手册区分券活动创建与直播间配置，并记录从活动查看读取配置标识、在直播购物袋或专享入口完成关联。 [京麦麦数字人直播·标准版（操作手册）](https://cloudmarket-product.s3.cn-north-1.jdcloud-oss.com/market/object/46cac9adf256e91b4269d9591308486f20230613112241660.pdf#page=17)

## 直播券创建成功后核验渠道挂载与用户展示 · **scn.coupon.channel-placement-proof@1**

把券配置和频道投放拆开确认。客服可定位看不到券是资格、挂载状态还是生效时窗问题。

营销创建活动后将其交给直播运营挂载。直播尚未开播，测试用户可能在不同终端或有不同购买资格。

核对活动修订、适用 SKU、渠道与领券窗口。把当次活动绑定到指定场次和入口，确认渠道回执。用正例和反例从消费者端观察，提供可回查的试验序号。

渠道回执与消费者观察分别落记录。活动创建成功而尚未挂载时，运营知道该去直播端处理。

## mall 适用商品试算与未支付回补实现观察 · **case.coupon.mall-scope-and-timeout@1**

在独立实现中回读商品范围、领取历史与订单取消的边界。

基于 Apache-2.0 下两个固定提交的 Java 服务、DDL、后台路由和页面组件的已有行为。

购物车查询按适用范围返回可用与不可用的券集合。订单超时取消分支恢复券使用状态。后台领取记录可按使用状态与订单编号筛选。

只依据已读提交和明确分支。金额精度、并发回补、已付款售后及多资金方都需自有系统验证，不能从所读分支外推。

该提交按全部商品、指定分类或指定商品进行购物车优惠券试算，产出可用或不可用的结果列表。 [mall 结账可用优惠券服务](https://github.com/macrozheng/mall/blob/dcaa93b3150352e5044708d7211b5bed0af4509f/mall-portal/src/main/java/com/macro/mall/portal/service/impl/UmsMemberCouponServiceImpl.java#L115-L168)

该提交在超时未支付订单取消处理中调用券使用状态更新。 [mall 订单超时取消服务](https://github.com/macrozheng/mall/blob/dcaa93b3150352e5044708d7211b5bed0af4509f/mall-portal/src/main/java/com/macro/mall/portal/service/impl/OmsPortalOrderServiceImpl.java#L268-L293)

后台券领取记录页包含使用状态和订单编号两项筛选。 [mall-admin-web 券领取记录页](https://github.com/macrozheng/mall-admin-web/blob/81fc17e5a19f452bd854b106a9d59fa1ed5c7eac/src/views/sms/coupon/history.vue#L169-L220)

## Saleor 券码拒绝信息和订单促销切换观察 · **case.coupon.saleor-reject-and-order-promo@1**

结账优惠是否适用可变，应用码结果需要明确信息，并支持按新购物车复核。

Saleor 商业 API 3.23.43 的公开错误说明和固定提交里的结账测试。适用范围以该源版本及频道配置为准。

公开文档区分目录促销和订单促销。提交中有用券替换订单促销的集成测试。API 可以把金额门槛或配送方式导致的拒绝转换为用户下一步动作。

固定源码快照和文档版本单独核对。第三方扩展、业务端部署版本、前端呈现和资金保留不由测试断言推定。

Saleor 文档描述目录促销所得价格可继续计算券优惠，而订单级促销的优惠不与券码一同生效。 [Promotions](https://docs.saleor.io/developer/discounts/promotions)

阅读到的集成测试断言加券后存在该券码，原有订单促销折扣记录不再保留。 [Saleor 结账增加券码的集成测试](https://github.com/saleor/saleor/blob/d2f08adcb5a3ab90d29ca2b7a4ea35bcadcc2947/saleor/graphql/checkout/tests/mutations/test_checkout_add_promo_code.py#L582-L605)

Saleor 3.23.43 的 API 资料列出门槛不足、配送方式未设置和结账过程优惠不再可用等不同原因。 [PromoCodeRejectionReason · API 3.23.43](https://docs.saleor.io/api-reference/discounts/enums/promo-code-rejection-reason)

该 PR 在 2026 年 10 月 5 日合并，记录了将粗粒度优惠券错误补充为结构化原因的演进意图。 [PR #19749 · 结账拒绝原因演进](https://github.com/saleor/saleor/pull/19749)

## 结账优惠码发现与回执的公开可用性观察 · **case.coupon.baymard-checkout-observations@1**

同一入口既要让已有券的用户用得上，又要让其他用户顺畅结账。

Baymard 公开研究文章记录购物车结账观察和两种展示方式。未取得的付费指南保留在研究队列。

该公开文章记录一位遇到空券码字段的参与者离开当前流程寻找优惠码。另一研究文章讨论应用券码时显示金额变化，使使用结果可识别。

个别可用性观察只能支持研究假设。不同人群、渠道上准确的查找率、使用率及交易增量需要对照验证。

Baymard 首发公开研究记录该次受试者在看到券码字段后离开结账寻找优惠的行为。 [Checkout Optimization: Minimize Form Fields](https://baymard.com/research-articles/checkout-flow-average-form-fields)

该公开研究指出，输入优惠码涉及金额变化时，商家可以采用显式应用动作或自动应用，并应使结果清楚可见。 [Checkout UX: Avoid “Apply” Buttons](https://baymard.com/research-articles/checkout-usability-apply-buttons)
