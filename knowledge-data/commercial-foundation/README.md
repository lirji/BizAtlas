# 商业化运营 · 规模化知识首轮

以下内容为探索候选。E0 为研究设计建议。带公开一手资料的观察另标 E1。正式采用需业务核验。

[交换批次](batch.json) · [来源登记](../sources/registry.json)

## 订阅与周期性计费

**cap.billing.subscription@1** · `CAPABILITY`

按订阅约定形成周期账单和权益变更记录。

- **level**　L1
- **outcome**　按订阅约定形成周期账单和权益变更记录。
- **boundary**　计费域提供应收和付款状态。权益域依据合同解释保留、降级或结束。

## 订阅续费扣款未立即确认

**scn.billing.renewal-pending@1** · `SCENARIO`

订阅状态、账单状态及权益生效时间分开可查。

- **actorTrigger**　续期日生成账单，扣款返回暂时无法确认。
- **path**　保存待收账单→区分需动作、可重试和确认失败→通知授权责任人→按合同决定宽限期和权益变更。
- **outcome**　订阅状态、账单状态及权益生效时间分开可查。
- E1　Stripe 订阅配合账单产生和付款收集，并维护订阅生命周期状态。 [Stripe · Subscription lifecycle](https://docs.stripe.com/billing/subscriptions/overview)

## 汇总订阅续期账单状态

**fn.billing.billing-status@1** · `FUNCTION`

查询本期账单、付款与权益的关系，用于催收和客户答复。

- **inputs**　订阅、账期、账单和渠道付款标识
- **behavior**　交叉核对实际回执和产品约定，返回待确认需要动作及用户下一步
- **outcome**　形成有来源标识的续费摘要。

## 订阅续费与异常账单列表

**ux.billing.renewal-list@1** · `UX_PATTERN`

财务按账期和付款结果区分延期、欠款与已恢复。

- **task**　定位订阅续费后仍需处理的账单
- **navigation**　平台运营端 / 商业化 / 订阅与计费 / 续费核对
- **layout**　周期指标、筛选、账单列表、订阅详情侧栏
- **elements**　订阅号、账期、币种、已收与应收、最近回执、续期与权益状态
- **actions**　查原账单、发起跟进、提示用户认证、出具授权导出摘要
- **states**　处理中提示下次复核时点，禁止未知时重复扣款
- **permissions**　财务范围与客户信息范围分开，结算策略修改独立审核。
