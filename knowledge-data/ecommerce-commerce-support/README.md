# 价格、库存与履约中心 · 设计参考

内容供业务系统设计研究。E1 对应具体产品的公开资料与适用限制。

[交换批次](batch.json) · [来源登记](../sources/registry.json)

## 价目与渠道报价

**cap.pricing.quotation@1** · `CAPABILITY`

为商品、数量、客户地点和渠道给出可追溯的报价。

- **level**　L1
- **outcome**　为商品、数量、客户地点和渠道给出可追溯的报价。
- **boundary**　负责计价与理由，促销资格由营销确认，订单保留采纳时快照。

## 价目版本与生效

**cap.pricing.price-schedule@1** · `CAPABILITY`

确保适用范围和生效窗口可查询、可审批。

- **level**　L2
- **outcome**　确保适用范围和生效窗口可查询、可审批。
- **boundary**　覆盖基础价、合同价和阶梯价的发布；历史订单始终读取成交快照。

## 价格试算与版本冻结

**cap.pricing.quote-evaluation@1** · `CAPABILITY`

让结算知道采用的价目版本、币种和价格组成。

- **level**　L2
- **outcome**　让结算知道采用的价目版本、币种和价格组成。
- **boundary**　试算可过期；费用、税和促销独立展示来源。

## 发布价目时发现适用范围重叠

**scn.pricing.overlap@1** · `SCENARIO`

拦截同优先级且不可区分的生效价。

- **actorTrigger**　运营提交定时发布价目表
- **path**　按 SKU、币种、客户组、渠道及半开时间区间比对→展示重叠记录→调整范围或优先级→记录审批.
- **outcome**　原有效版本继续可用，审批回执说明冲突及替换点。

## 发布定时生效价目版本

**fn.pricing.publish-schedule@1** · `FUNCTION`

发布调度重试使用同一审批单，生效边界可回查。

- **inputs**　价目版本、范围、时区、有效起止、审批回执
- **behavior**　生成有效区间并检查相同作用域，同级冲突拒绝；核对期望版本后原子切换
- **outcome**　回传生效状态、冲突明细、旧新版本引用。

## 企业采购变更数量跨越阶梯价

**scn.pricing.tier-break@1** · `SCENARIO`

重新试算最小量、增量与数量区间，原报价仍可追溯。

- **actorTrigger**　买方把报价草稿从一个数量区间改到另一区间
- **path**　校验起订与步长→按企业地点查合约价→显示差额和时效→由采购人员重新接受
- **outcome**　提交使用新报价快照；过期前的历史报价仍可审计。

E1 · Shopify B2B 将进量单位、起订量和数量优惠分别配置。 [Understanding quantity rules](https://help.shopify.com/en/manual/b2b/catalogs/quantity-pricing)

## 生成可复算的价格试算快照

**fn.pricing.create-snapshot@1** · `FUNCTION`

返回分项、版本、计算时刻和有效期。

- **inputs**　SKU、数量、币种、企业地点、渠道和期望交付
- **behavior**　匹配有效价目→计算促销与税费依约拆分→输出原因、版本和截止时间；提交阶段比较请求范围指纹
- **outcome**　报价标识、净额、差额确认条件以及报价缺失原因。

## 报价范围变化必须重算

**rule.pricing.scope-requote@1** · `RULE`

锁价只覆盖已接受的订单行、数量及约定期限。

- **condition**　企业地点、数量、币种或配送条件变化
- **decision**　比对快照维度，超出冻结边界则重算并向买方确认差额
- **counterexample**　采购把数量从 9 改成 10 后复用原单价，跨越阶梯却没有重新确认。

## 版本化价目与报价对象

**model.pricing.pricebook@1** · `DOMAIN_MODEL`

价目与成交快照保留各自身份及时间轴。

- **entities**　PriceBook、PriceRevision、PriceLine、Quote、QuoteLine 与 AdjustmentAllocation
- **identity**　价目版本在同价目递增；报价以签发方与报价编号标识；报价行引用 SKU 及选中的价目版本
- **invariants**　已接受的报价行保留当时币种和舍入过程；同优先级同范围的有效区间互斥。

## 从价目发布到成交快照

**flow.pricing.release-to-quote@1** · `FLOW`

串起报价审批、试算、接收与再次确认。

- **startEnd**　运营有审批后的价目草案，终点是订单持有不可变报价或明确拒绝
- **steps**　范围重叠检测→到期切换→客户范围匹配→逐行拆分金额→提交时核验有效期并写快照
- **branches**　计算后价目更新可在有效期内按锁价承诺接受；数量改变、币种不符或报价过期要求重新确认。

## 价目版本发布与冲突预览

**ux.pricing.pricebook-editor@1** · `UX_PATTERN`

运营核对新旧价格差异和实际生效范围。

- **task**　运营核对新旧价格差异和实际生效范围。
- **navigation**　定价管理 / 价目版本 / 发布预览
- **layout**　版本摘要、适用范围、价格行差异、重叠清单及审批回执
- **elements**　价目版本、币种、适用企业地点、渠道、生效起止、受影响 SKU，按冲突严重度筛选。
- **actions**　校验差异→试算单 SKU→提交对应组织审批；审批后不可编辑原版本。
- **states**　时区不明确、相同作用域重叠或审批版本已变化时展示应修项；保留暂存草案。
- **permissions**　价格运营只管有权渠道；审批人需具备独立价格审批权限。

## 库存预占台账

**cap.inventory.reservation-ledger@1** · `CAPABILITY`

管理库存承诺的创建、确认和释放，便于追究每次变更。

- **level**　L2
- **outcome**　管理库存承诺的创建、确认和释放，便于追究每次变更。
- **boundary**　实物数量由库存流水或 WMS 入出库维护；承诺编号可追溯。

## 库存预占过期碰到支付成功

**scn.inventory.expiry-vs-payment@1** · `SCENARIO`

支付结果和库存结果独立核对，补偿同一承诺。

- **actorTrigger**　订单预占到期的同时收到成功支付事件
- **path**　针对同一预占读取当前状态→尚持有则确认→已释放则重试分配或进入退款决策→记录关联支付和补偿
- **outcome**　不会扣减已释放数量，买方能看到库存确认中或可解释的退款结果。

## 按原因登记库存盘点差异

**fn.inventory.journal-adjustment@1** · `FUNCTION`

在不改变历史流水的情况下解释可售不足和账实差异。

- **inputs**　SKU、地点、状态分区、差异量、盘点批次及理由
- **behavior**　以对账版本确认数量→大额差异送审批→提交唯一原因单和增减流水→回传新余额或冲突
- **outcome**　得到审计记录与受影响承诺范围。

## 盘点发现可售数量小于待发承诺

**scn.inventory.count-mismatch@1** · `SCENARIO`

已确认订单保留承诺风险与运营处置入口。

- **actorTrigger**　仓库发现同一货位实存低于账面
- **path**　校准盘点范围并冻结高差异位置→登记调整→筛查同 SKU 未发承诺→通知履约改派或欠货处置
- **outcome**　盘点差异可追溯，承诺风险回到履约侧。

## 现货、可售、锁定与在途对象

**model.inventory.stock-state@1** · `DOMAIN_MODEL`

库存余额和承诺用单独对象记录，库存回执可重算。

- **entities**　StockBalance、StockJournal、Reservation、TransferLine
- **identity**　余额键为所有权主体、SKU、地点与状态分区；预占令牌关联原订单行与到期时间
- **invariants**　在途不会计入立即可售；相同流水号只计一次；退款成功不自动恢复已出库现货。

E1 · Shopify 公开说明在途不进入可售，现货在其产品中由可售、已承诺及不可售构成。 [Inventory states](https://help.shopify.com/en/manual/inventory-and-locations/fundamentals/inventory-states)

## 库存承诺缺口率

**metric.inventory.reservation-shortfall@1** · `METRIC`

衡量被承诺库存无法从原候选地点兑现的影响。

- **population**　当地时区日内到期或进入分拣的已确认库存承诺行
- **calculation**　出现一个或多个净未满足数量的承诺行数 ÷ 同群组确认承诺行数；按仓、渠道、SKU 追踪；零分母显示无样本
- **exclusions**　排除明确预售、已主动撤销及重复回执；改派成功单独计恢复时长。

## 预占释放与支付回执竞态验收

**check.inventory.expiry-race@1** · `CHECK`

验证乱序回执、重复释放及后续补偿的库存影响。

- **setup**　同 SKU 可售 1，订单 A 占用 1；允许推进模拟时钟
- **action**　让超时释放与支付确认并发，重试释放，再使订单 B 竞争；分别回放支付先到和释放先到
- **assertions**　库存不为负；A/B 最多一单持有效占用；释放胜出时原 A 不复活，出现且只出现一个恢复/退款决策。

## 库存占用与差异核对页

**ux.inventory.reservation-ledger@1** · `UX_PATTERN`

定位已到期与已承诺的库存占用，并登记差异。

- **task**　定位已到期与已承诺的库存占用，并登记差异。
- **navigation**　库存管理 / 占用及差异
- **layout**　当前余额与可售、占用时间线、差异记录及影响订单
- **elements**　SKU、地点、占用编号、承诺量、到期时刻、差异原因，默认剔除已归档。
- **actions**　查看权威余额→预览影响→提交盘点差异审批；不能在此重复释放。
- **states**　占用已关闭时展示最近回执。盘点与出库并发冲突时提示刷新，保留盘点原因。
- **permissions**　仓管按仓库与所有权主体编辑，运营可只读核对关联订单。

## 订单履约组织

**cap.delivery.commitment@1** · `CAPABILITY`

按订单行、地点及交付时间规划可执行履约，并跟踪承诺。

- **level**　L1
- **outcome**　按订单行、地点及交付时间规划可执行履约，并跟踪承诺。
- **boundary**　订单负责客户契约；履约负责执行任务、地点、交付及异常回执。

## 多地点路由与改派

**cap.delivery.assignment@1** · `CAPABILITY`

在分配约束下将行和数量分派到地点，保留依据和改派回执。

- **level**　L2
- **outcome**　在分配约束下将行和数量分派到地点，保留依据和改派回执。
- **boundary**　未交运部分才可直接改派；已交运走拦截或逆向。

## 门店取货及交运回执

**cap.delivery.handover@1** · `CAPABILITY`

按任务跟踪待备、待提、交付完成和可取消条件。

- **level**　L2
- **outcome**　按任务跟踪待备、待提、交付完成和可取消条件。
- **boundary**　凭证核对属于交付，售后裁决及退款由对应域执行。

## 单仓不齐时拆分与改派

**scn.delivery.split-routing@1** · `SCENARIO`

仅对未出库且实际可改派的剩余量产生新任务。

- **actorTrigger**　首选仓缺一行或缺部分数量
- **path**　对当前任务按仓库存与范围试算→计算承诺时差和运费→保留已出库回执→回收失败占用后改派
- **outcome**　同一行的所有有效任务量之和不超过剩余可履约量。

E1 · Shopify 按顺序应用仓路由规则，可先尽量减少拆单，再按其他条件排序。 [How order routing works](https://help.shopify.com/en/manual/fulfillment/setup/order-routing)

## 改派订单剩余履约行

**fn.delivery.reassign-lines@1** · `FUNCTION`

用原任务版本和新地点承诺避免重复分派。

- **inputs**　订单行、剩余数量、原任务版本、拟改派地点和理由
- **behavior**　核对原分派状态及目标仓预约→冻结旧任务可改数量→改派成功确认两端回执；失败进入原任务补偿队列
- **outcome**　新任务与旧任务映射、剩余数量及新履约时限。

## 门店备货后到店自提

**scn.delivery.pickup-handover@1** · `SCENARIO`

取货凭证对门店与履约任务单次生效。

- **actorTrigger**　买方下单选门店且已完成允许交付的付款条件
- **path**　分配门店、备货→发待提通知→核对门店及凭证→记录签收；超时由门店回收并通知订单处理
- **outcome**　具有门店、签收或逾期凭证及操作时刻，重复核销返回原回执。

E1 · Shopify 自提实务显式区分备妥可取与顾客实际取走两个时点。 [Fulfilling pickup in store orders](https://help.shopify.com/en/manual/fulfillment/setup/delivery-methods/pickup-in-store)

## 确认到店交付并生成核销回执

**fn.delivery.confirm-pickup@1** · `FUNCTION`

交付员复核本店任务和提交凭证，返回单次结果。

- **inputs**　门店、履约编号、脱敏取货凭证、操作者、动作指纹
- **behavior**　核对凭证有效性、允许交付的付款状态及待领取任务；确认一次后保存回执；超时先查询状态再重试
- **outcome**　取货时刻、签收结果及不能核销的原因。

## 行级余量限制拆批与改派

**rule.delivery.fulfillment-remainder@1** · `RULE`

已有交运回执的数量只通过正式逆向流程变化。

- **condition**　分派、改派或重新出库前
- **decision**　将已取消和已出库量从承诺数量扣除，限制未完成的有效任务量；保留各次交付回执
- **counterexample**　包裹已出库后，客服取消该任务并给另一仓全量分派，可能把一份承诺交付两遍。

## 多地点履约与自提交付流程

**flow.delivery.route-handover@1** · `FLOW`

按订单行组织配送或自提回执。

- **startEnd**　订单生成履约需求，终点是行级已交付、逆向或具名异常队列
- **steps**　路由试算→库存确认→按仓/店拆任务→备货→交运或待自提→签收→向订单同步履约结果
- **branches**　占用不足只重排剩余行；已出库取消走拦截或售后；到店超时结合库存回收和退款规则。

## 按承诺交付达成率

**metric.delivery.promise-attainment@1** · `METRIC`

用原承诺窗口复核配送与门店交付。

- **population**　统计期内承诺截止的有效履约任务，按购买时当地时区
- **calculation**　首次有效签收或核销不晚于原承诺上限的任务数 ÷ 有效任务数；修订承诺另列，不回写旧分母
- **exclusions**　剔除客户在拣配前主动取消，区分已超时和仍在约定窗口内。

## 订单行与履约任务对象

**model.delivery.work-item@1** · `DOMAIN_MODEL`

单笔交易可有多个执行任务，各任务留存回执。

- **entities**　FulfillmentDemand、FulfillmentItem、Assignment、Package、PickupReceipt
- **identity**　行需求引用订单行及修订；任务编号独立；取货回执与任务和门店绑定
- **invariants**　任务关闭不是交易关闭；已交运不可直接重派；取消与逆向按原交付数量对账。

## 履约任务分派与改派页

**ux.delivery.task-console@1** · `UX_PATTERN`

仓配运营预览缺货影响和可改派的订单行。

- **task**　仓配运营预览缺货影响和可改派的订单行。
- **navigation**　履约管理 / 履约任务 / 改派
- **layout**　任务状态、地点库存和服务范围、行级剩余量、改派差异与回执
- **elements**　任务编号、原地点、目标地点、已出库及剩余数量、承诺截止；筛异常和超时。
- **actions**　试算候选地点→选择剩余行→确认新承诺差异→提交改派。
- **states**　无候选仓进入缺货队列；已出库行锁定；并发冲突刷新任务版本。
- **permissions**　按仓配组织授权，超出承诺或运费阈值的审批由运营主管处理。

## 门店自提交付工作台

**ux.delivery.pickup-desk@1** · `UX_PATTERN`

店员核对本店待取任务并完成单次核销。

- **task**　店员核对本店待取任务并完成单次核销。
- **navigation**　门店工作台 / 自提订单 / 核销
- **layout**　任务摘要、备货状态及领取时效、核销回执
- **elements**　脱敏订单号、门店、状态、待取截止、条目和数量。
- **actions**　标记备妥、重新发送通知、验证并确认取货、查询原回执。
- **states**　门店错误、已领、凭证过期、付款未确认分别反馈，禁止统一当作可再核销。
- **permissions**　只允许店员处理所属门店，不显示其他门店的订单或完整凭证。
