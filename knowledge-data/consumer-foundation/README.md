# C 端应用场景 · 规模化知识首轮

以下内容为探索候选。E0 为研究设计建议。带公开一手资料的观察另标 E1。正式采用需业务核验。

[交换批次](batch.json) · [来源登记](../sources/registry.json)

## 消费者下单确认

**cap.consumer.checkout@1** · `CAPABILITY`

让消费者在提交前验证商品、费用、配送承诺与当前可用优惠。

- **level**　L1
- **outcome**　让消费者在提交前验证商品、费用、配送承诺与当前可用优惠。
- **boundary**　结算页保存确认语境，交易订单和渠道支付拥有各自权威状态。

## 结算恢复时确认失效报价

**scn.consumer.requote@1** · `SCENARIO`

仅使用消费者确认的新快照，仍有效的输入保留。

- **actorTrigger**　消费者从登录或支付失败返回，购物车已变化。
- **path**　找回草稿→重新读取价格、支持配送和库存→标明变更项→确认后重新提交。
- **outcome**　仅使用消费者确认的新快照，仍有效的输入保留。
- E1　Shopify 结账期间会检查购物车对应的库存，库存不足会显示错误。 [Shopify · Shopify Checkout](https://help.shopify.com/en/manual/checkout-settings)

## 展示结算变化和可恢复输入

**fn.consumer.preview-requote@1** · `FUNCTION`

重新计算报价后显示差异原因和可继续的条件。

- **inputs**　结算草稿、当前渠道、用户范围和报价版本
- **behavior**　按同一币种比较行、运费和优惠；敏感字段不回显给另一账户
- **outcome**　聚焦有变化的条目，提供返回修改与重新确认。

## 消费者结算确认页

**ux.consumer.checkout@1** · `UX_PATTERN`

在结算变化后保护用户确认和原有输入。

- **task**　核对交易承诺后有意识提交
- **navigation**　消费者端 / 购物车 / 结算确认
- **layout**　地址与交付区域、商品清单、费用与确认栏，下方更新摘要
- **elements**　商品名、规格、行价、总额、优惠、时效、订单备注及条款入口
- **actions**　更换地址、修改配送、试算优惠、确认变化、提交
- **states**　库存不足回到商品选择，报价变化聚焦原行；处理中保留草稿并提示继续查询
- **permissions**　账户只能读本人订单及授权地址，登录前后确认草稿归属。
