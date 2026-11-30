# 开放平台 · 规模化知识首轮

以下内容为探索候选。E0 为研究设计建议。带公开一手资料的观察另标 E1。正式采用需业务核验。

[交换批次](batch.json) · [来源登记](../sources/registry.json)

## 事件订阅与交付

**cap.integration.delivery@1** · `CAPABILITY`

让外部应用通过授权事件通知和补齐查询维持业务状态。

- **level**　L1
- **outcome**　让外部应用通过授权事件通知和补齐查询维持业务状态。
- **boundary**　事件订阅和重放负责可观察交付，下游业务仍依据权威资源处理。

## 外部订阅事件重复和乱序后对账

**scn.integration.duplicate-delivery@1** · `SCENARIO`

多次通知只关联合法事件，未对齐项进入运营队列。

- **actorTrigger**　合作方收到同一资源的重复或乱序状态通知。
- **path**　按来源与事件标识去重→比较事件与记录时间→向权威查询补齐差异→记录处理依据和重放结果。
- **outcome**　多次通知只关联合法事件，未对齐项进入运营队列。
- E1　Shopify 的 Webhook 文档说明事件可能乱序，并建议实现补齐对账。 [Shopify · What to expect](https://shopify.dev/docs/apps/build/webhooks)

## 归并事件回执与权威状态

**fn.integration.reconcile-event@1** · `FUNCTION`

把通知视为核对入口并记录重放结果与差异。

- **inputs**　租户、订阅、事件标识、资源身份及观察时间
- **behavior**　身份及许可核对，按事件去重，对需要回补的记录查询权威状态
- **outcome**　返回重复、待核、已收敛或受限。

## 订阅交付与对账日志页

**ux.integration.event-log@1** · `UX_PATTERN`

运营按应用、事件类别和时间回查事件回执及异常。

- **task**　诊断授权事件的重复、失败及补齐
- **navigation**　开放平台 / 接口运营 / 事件订阅 / 交付日志
- **layout**　应用筛选、分组列表、回执详情及补齐状态
- **elements**　应用号、主题、事件号、业务实体、尝试时间、回执码、处理结果
- **actions**　查询、查看脱敏回执、请求重放审核、查应用权限
- **states**　许可过期停止展示受限字段，应用频率高显示聚合与准确查询区间
- **permissions**　按授权应用域访问，重放再验证通知对象。
