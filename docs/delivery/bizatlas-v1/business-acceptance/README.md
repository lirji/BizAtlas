# BizAtlas 业务任务可完成度

本轮用 30 个业务设计任务检查用户能否从可读知识得到可以评审的方案。为每题预先固定目标、输入、必要系统、关键分支和期望产物。任务覆盖已有业务模块，凭证与运营数据均为构拟。 [任务与判定清单](tasks.tsv)

## 验收方法

1. 按任务给系统规划输入原始需求，保存带精确证据的推荐、遗漏系统和适用条件。
2. 按锁定发行从地图打开系统、查看页面和办理材料。下载指定系统的研究包，核对能力、场景、功能、菜单、页面、流程、规则、异常、上下游和研发验收。未通过导出门槛时记录原因，另从页面读获授权的单项参考。
3. 对每题检查能否根据正文描述正例、失败分支、权威回执和能继续的操作。候选证据用固定版本定位，自动检索提示仍需读正文核对适用范围。
4. AI 助手先用任务短名检索，再用精确卡片标题回查。MCP 查同发行系统和卡片正文，报出不能取证的位置。按现有本地检索模式执行。
5. 方案可以进入限定范围的产品评审时记为「可形成方案」。关键业务规则、流程、包、必要系统或者证据缺失时记为「部分覆盖」。AI 任务词未命中保留独立记录，以便改善入口。正式核验仍需要真实岗位、渠道规则、实际单据和试点结果。

## 复跑

启动现有本地 Java、MySQL 和网页服务后，运行以下命令。结果包含业务条款匹配、阅读版本、规划与检索记录，浏览器回执另存。工作台任务依据下表的具体缺口创建。

```sh
uv run --no-project --with jsonschema --with 'openapi-spec-validator>=0.7,<0.8' \
  python scripts/verify_business_tasks.py --release 52 --out .runtime/business-52.json
node scripts/audit_business_tasks_browser.mjs \
  .runtime/business-52.json .runtime/business-browser-52.json
```

## R52 实际走查

30 题中，24 题可形成限定方案，6 题部分覆盖。浏览器在 30 题打开精确依据，规划在 29 题覆盖预期系统，29 题可完整导出所选研究包，MCP 在 30 题读到系统及精确正文。AI 按任务短名直接命中 6 题，补充精确卡片标题后命中 30 题。BA12 的地图可继续读单项证据，店铺和商家两个研究包仍返回 `UNKNOWN_CONDITION`。BA18 在 R51 缺下架和申诉规则，R52 已补齐本题限定输入。 [逐题结果与工作台回执](results-r52.json)

| 编号与任务 | 走查形成的方案材料 | 剩余缺口及任务 |
| --- | --- | --- |
| BA01 注册登录 | 会话撤销按单设备或全端区分，回原业务前重新验证本次会话。 [精确依据](http://127.0.0.1:15173/knowledge/cap.account.session-control/1?release=52) | 验证码重复提交后，节流与原订单恢复的组合验收仍缺，规划未联上账户管理。 工作台 #122、#123。 |
| BA02 优惠券 | 使用有效批次停发，渠道未证实则保留传播中；原券回补按订单行分摊，预算继续对账。 [精确依据](http://127.0.0.1:15173/knowledge/scn.coupon.stop-issuance/1?release=52) | 可形成限定方案。 |
| BA03 搜索运营 | 同义词回放保留精确型号和可售条件，按发布回执确认每个索引并隔离失效区。 [精确依据](http://127.0.0.1:15173/knowledge/case.search.synonym-platform-semantics/1?release=52) | 可形成限定方案。 |
| BA04 广告投放平台 | 华南停投按送达时刻区分迟到与真新增，跨期无效调账保持十一月 100.00 元，新期只冲回 2.50 元。 [精确依据](http://127.0.0.1:15173/knowledge/check.ads.two-region-delivery/1?release=52) | 可形成限定方案。 |
| BA05 个人中心 | 本人从拆包售后回个人中心，退款、券与积分各读原凭证。客服撤权后使用通用帮助入口。 [精确依据](http://127.0.0.1:15173/knowledge/scn.consumer.profile-service.overview/1?release=52) | 可形成限定方案。 |
| BA06 消息通知 | 旧版退款推送作为历史摘要，已发送的邮件与站内撤回独立，授权后回原业务 v6。 [精确依据](http://127.0.0.1:15173/knowledge/case.consumer.order-notice-recovery.platform-practice/1?release=52) | 可形成限定方案。 |
| BA07 新人专区与首单增长 | 两入口得同一 V-L21 和一笔预算占用。部分退款仍计作有效首单，全退按活动版重判资格。 [精确依据](http://127.0.0.1:15173/knowledge/cap.coupon.redemption-reversal/1?release=52) | 可形成限定方案。 |
| BA08 成长任务 | 三笔贡献按发生窗口重算，迟到只计一次。退款发生时分别处置待发、结果未知和已用奖励。 [精确依据](http://127.0.0.1:15173/knowledge/cap.marketing.checkin/1?release=52) | 可形成限定方案。 |
| BA09 邀请裂变 | 匿名 REF-A 不取得归属，REF-B 经合法绑定胜出。冷却期退款解占，双边奖励分别回查和补偿。 [精确依据](http://127.0.0.1:15173/knowledge/scn.growth.referral-reward.bind/1?release=52) | 可形成限定方案。 |
| BA10 会员积分 | 积分按批次拆分可用、冻结、兑换和到期，退款关联原订单交易键，兼顾重复回执。 [精确依据](http://127.0.0.1:15173/knowledge/fn.points.credit-from-order/1?release=52) | 可形成限定方案。 |
| BA11 会员中心与等级 | 等级按交易及规则版重算，退货后读取新决定。旧已核销权益不按新决定覆盖，续发凭新的等级决定去重。 [精确依据](http://127.0.0.1:15173/knowledge/cap.operation.tier/1?release=52) | 可形成限定方案。 |
| BA12 多商家店铺 | 资质审批和获准营业可从地图继续读；停业和存量订单分离。 [精确依据](http://127.0.0.1:15173/knowledge/cap.shop.intake/2?release=52) | 整包依赖条件未确认，保证金退回、未结订单和纠纷处置缺少组合验收。 工作台 #124、#125。 |
| BA13 购物车恢复 | 购物车重新检查商品可售、价格与权益，失效单行从当前草稿替代，其余交易对象保持可继续。 [精确依据](http://127.0.0.1:15173/knowledge/cap.ecommerce.cart/1?release=52) | 可形成限定方案。 |
| BA14 售后与支付 | 按原支付拆分退款，未知渠道沿同一退款号查询，已到账的一路保留独立凭证。 [精确依据](http://127.0.0.1:15173/knowledge/ux.aftersale.split-refund-desk/1?release=52) | 可形成限定方案。 |
| BA15 审批转派与并发 | 转派、超期、撤回和提交均按最新授权与版本，旧处理人结果保留审计，业务仍看 ERP 回执。 [精确依据](http://127.0.0.1:15173/knowledge/scn.approval.routing/1?release=52) | 审批转派研究包缺一条包含撤回、下游执行与业务更正的流程。 工作台 #126、#127。 |
| BA16 后台导入导出 | 预览和执行分开，成功行应保留，失败可按原行和修订重试；导出阶段再核作用范围。 [精确依据](http://127.0.0.1:15173/knowledge/ux.generic.import-review/1?release=52) | 可形成限定方案。 |
| BA17 CPS佣金结算 | 按原订单和推广归因算净佣金，确认过的期次保持原数，部分退款按原行进入下一期间冲减。 [精确依据](http://127.0.0.1:15173/knowledge/cap.commercialization.cps/1?release=52) | 可形成限定方案。 |
| BA18 开放平台接入 | 机构审核、沙盒、应用版本、API 版本和租户授权分别确认；下架后按原处置申诉，未批准租户保持原范围。 [精确依据](http://127.0.0.1:15173/knowledge/cap.integration.developer/1?release=52) | 可形成限定方案。 |
| BA19 Webhook订阅交付 | 回执乱序时按事件与权威资源查询；重投必须经过申请审核，保留原始载荷版本。 [精确依据](http://127.0.0.1:15173/knowledge/scn.integration.duplicate-delivery/1?release=52) | Webhook 包未返回可执行的订阅撤权、重放许可和去重顺序规则。 工作台 #128、#129。 |
| BA20 CRM销售管理 | 原渠道事件去重，并发领取只给一人，商机交接未知时按原来源重查。 [精确依据](http://127.0.0.1:15173/knowledge/rule.crm.lead-recycle/1?release=52) | 可形成限定方案。 |
| BA21 企业报价至销售订单 | 合同与报价有独立版本，未审批修订不覆盖冻结承诺，拒收回签原订单行。 [精确依据](http://127.0.0.1:15173/knowledge/scn.crm.quote-contract-handoff/1?release=52) | 可形成限定方案。 |
| BA22 ERP采购到应付 | 收货冲回将可匹配 60 件调整到 55 件，必要时重新挂起应付，重复审批只回一条凭证。 [精确依据](http://127.0.0.1:15173/knowledge/check.erp.receipt-hold-release-on-revision/1?release=52) | 可形成限定方案。 |
| BA23 ERP库存盘点 | 盘点需要冻结时点、差异理由和批准后的调整凭证。 [精确依据](http://127.0.0.1:15173/knowledge/scn.erp.inventory/1?release=52) | 在途收发、库存总账与仓储原单需要同键对比，缺盘点时碰撞的组合验收。 工作台 #130、#131。 |
| BA24 供应链跨仓调拨 | 发运 100 件、实收 70 件后在途 30 件。按发运批次登记两设备的并发尾量，第二次查原回执，实收封顶 100 件。 [精确依据](http://127.0.0.1:15173/knowledge/check.scm.partial-receipt-race/1?release=52) | 可形成限定方案。 |
| BA25 WMS波次与装车 | 核对短拣及欠量，装车重放查询原交接号，已退回但未实收的箱体仍在途。 [精确依据](http://127.0.0.1:15173/knowledge/flow.wms.outbound-and-return/1?release=52) | 可形成限定方案。 |
| BA26 SaaS租户与订阅 | 双租户分别审批和准备资源，套餐、席位及用量入同一分段账单，退出后依凭证迁移和撤权。 [精确依据](http://127.0.0.1:15173/knowledge/rule.saas.tenant-lifecycle.conditions/1?release=52) | 可形成限定方案。 |
| BA27 用户行为漏斗 | 对原发生窗内的迟到支付复算，闭合漏斗按先后顺序去重；无授权身份保持匿名，支付独立查源单。 [精确依据](http://127.0.0.1:15173/knowledge/ux.analytics.checkout-funnel/1?release=52) | 可形成限定方案。 |
| BA28 单主体管理月结 | 先完成制造、对账和成本差异审批再锁期，下一期更正可回溯原凭证，旧管理报表保留。 [精确依据](http://127.0.0.1:15173/knowledge/cap.r2r.month-close/1?release=52) | 可形成限定方案。 |
| BA29 MRP到MES与QMS | 保留冻结计划、齐套缺料和有限产能，现场工单报工独立，返工经过质检后再入库。 [精确依据](http://127.0.0.1:15173/knowledge/fn.p2m.capacity.execute/1?release=52) | 可形成限定方案。 |
| BA30 内容治理 | 复核可撤回原处置，其他限制继续生效，按内容状态确认恢复。 [精确依据](http://127.0.0.1:15173/knowledge/rule.community.decision-and-effect/1?release=52) | 面向普通用户与独立复核员的证据字段、展示与拒绝路径需形成独立权限参考。 工作台 #132、#133。 |

14 张工作台任务已在本机回读，分别补齐业务判定、研发走查和 AI 检索。#134–#135 对照短任务名与精确命中，优先复核广告、消息、新人与两类增长任务。

## R53–55 原题复验

沿用 `tasks.tsv` 的 30 题、系统范围和业务验收条款。R55 的 30 题均可在限定业务范围进入产品评审。网页、规划、可下载研究包、AI 短任务词和 MCP 均读到固定业务范围的精确资料。栏目齐备与能形成所限定的 30 个方案按不同范围记账。 [逐题验收和 #122–#135 回执](results-r55.json)

### 自然语言检索

R52 的 24 个短名失例中，22 个没有取得候选，另两题分别是注册登录只有非验收证据、消息通知命中身份知识。原入口只用独立关键词字段，以整段文字匹配。先复用术语、现有目录、正文和精确关系，再归集可读候选。网页业务问题可直接检索，指定专题仍限制业务范围，同一处也支持网页搜索和 MCP 搜索。明确证据不足的样本继续用于选型评估。

| 测试输入 | 同发行改善前 R52 | 同发行改善后 R52 | R55 既有证据 | R55 当期证据 |
| --- | ---: | ---: | ---: | ---: |
| 原任务短名 | 6/30 | 29/30 | 28/30 | 30/30 |
| 原任务需求 | 4/30 | 30/30 | 29/30 | 30/30 |
| 自然语言换说 | 1/34 | 27/34 | 26/34 | 29/30 |

前三列用 R52 已固定的精确业务证据，检查前六条中是否出现。R55 的当期列仍用原任务业务条款，加入新发行中能支持原条款的精确卡片。34 个换说含四道探索题，用来复查新人跨模块、计费单位、退店保证金及商品召回歧义。这四题单独对照预期模块及正文，当期业务条款分母为 30。R55 的 34 道换说均获得预期模块相关引用。BA22 采购收货与应付的换说找到模块和匹配工作台，前六条仍缺原题要求的完整证据，商品召回题只核到了原订单的可读资料。原题业务走查使用候选原文、完整上下游和适用状态作实质判断。全流程未使用外部模型，模型生成的解释准确性仍待验证。

固定 R52 时原短名首条证据的平均倒数排名从 0.136 到 0.699，当前对照证据为 0.663。原短名 p95 从 169 毫秒到同发行的 407 毫秒，R55 为 433 毫秒。返回模块、问法和精确证据逐题可查。单机并发评测中的延迟包括 HTTP 和 MySQL 读回。 [固定问法](natural-language.tsv) · [检索差异、延迟和失败保留](natural-language-results.json)

```sh
uv run --no-project --with jsonschema --with 'openapi-spec-validator>=0.7,<0.8' \
  python scripts/verify_business_tasks.py --release 55 --out .runtime/business-55.json
uv run --no-project --with jsonschema --with 'openapi-spec-validator>=0.7,<0.8' \
  python scripts/verify_natural_discovery.py --release 55 --question-only \
  --business-receipts .runtime/business-55.json --out .runtime/retrieval-55.json
```

## R61 原题与独立盲测

原任务与题干保留。R61 的原 30 项业务任务各有关键条款、产品或业务资料、系统规划、研究包和 MCP 回执，均能进入限定范围的产品评审。按当期已验收证据口径，原任务短名、原任务描述和原 30 道自然换说均命中 30/30。原换说仍保留对固定历史证据的评分。BA22 的问法涉及部分收货、两张发票并行匹配、收货冲回和冻结应付；本次在第一条返回新验收 `check.erp.partial-receipt-two-invoices-restart@1`，并保留原匹配规则及工作台引用。

另用 12 道在本批补齐之前已定稿的问题比较 R55 和 R61。问题只输入自然原文，按返回的证据标识和精确版本进一步回查正文。两版均为 4/12，命中题号为 HO02、HO03、HO08、HO12。8 个失败样本继续保留。R55 与 R56 的本地检索请求 p95 为 208 与 175 毫秒，R61 为 496 毫秒，测量时并行运行其他本地验收，结果不能归因于单个改动。各次只做本地检索，外部模型用量为空。外部回答内容、生成时延及成本暂无证据。 [固定问卷](holdout-r56.tsv) · [运行回执](results-r61-topic-closure.json)

```sh
uv run --no-project --with jsonschema --with 'openapi-spec-validator>=0.7,<0.8' \
  python scripts/verify_retrieval_holdout.py --release 61 --out .runtime/holdout-r61.json
```
