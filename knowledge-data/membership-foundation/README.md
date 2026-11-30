# 用户及会员 · 规模化知识首轮

以下内容为探索候选。E0 为研究设计建议。带公开一手资料的观察另标 E1。正式采用需业务核验。

[交换批次](batch.json) · [来源登记](../sources/registry.json)

## 账户生命周期

**cap.account.identity@1** · `CAPABILITY`

保留可识别账户并保护登录方式及授权变更。

- **level**　L1
- **outcome**　保留可识别账户并保护登录方式及授权变更。
- **boundary**　购买、会员权益和账户凭证分开，绑定变更需重新确认主体。

## 更换账户登录邮箱

**scn.account.change-email@1** · `SCENARIO`

账号稳定标识不变，变更证据和适用策略可追踪。

- **actorTrigger**　客户仍能证明登录主体，希望把登录邮箱变更到新地址。
- **path**　校验会话及原身份→确认新地址归属和账户占用→登记变更→通知原渠道并记录撤销方式。
- **outcome**　账号稳定标识不变，变更证据和适用策略可追踪。
- E1　Shopify 客户账号可以使用发送到邮箱的一次性验证码登录。 [Shopify · Sign-in experience](https://help.shopify.com/en/manual/customers/customer-accounts)

## 绑定并确认新的登录联系方式

**fn.account.bind-contact@1** · `FUNCTION`

验证主体是否有权把新地址绑定到现有账户。

- **inputs**　账户标识、新地址、确认凭据和版本
- **behavior**　原账户归属与新地址确认分开处理，遇到冲突交给复核。防止向未授权人格暴露另一账户
- **outcome**　返回绑定状态和安全通知任务。

## 账户联系方式变更页面

**ux.account.identity-detail@1** · `UX_PATTERN`

让消费者核对登录方式并查看可恢复路径。

- **task**　安全更换账户联系方式
- **navigation**　消费者端 / 个人中心 / 账户安全 / 登录方式
- **layout**　当前脱敏值、新地址确认区、近期安全活动
- **elements**　账号、脱敏邮箱、新地址、确认状态与时限
- **actions**　提交变更、返回确认、撤销未完成变更、请求恢复
- **states**　关联冲突只提示安全处理入口，保留待确认状态
- **permissions**　本人访问，敏感令牌及原始联系信息不保存到展示日志。
