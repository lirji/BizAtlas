# BizAtlas 行业解决方案

R73 的三个行业核心系统沿现有规划和 MCP 入口导出。按行业选择一套方案，再根据实际经营主体、经营模式和证据范围确认系统组合。必选项支撑本批核心任务。推荐项按第二阶段引入。可选项按业务及合同选择。下表的业务案例及数值均为构拟。

单厂离散装配的 P2M 组合在 R81 更新到第 3 版。ERP、MES、QMS 保留各自权威凭证，按工厂的工程变更和维修职责纳入 PLM、EAM。PLM 以 ERP、MES 实际接收确定换版范围，EAM 以当前验收和生产接收确定复机范围。跨厂版本推广、预防性维护和资本化另取证。 [P2M 第 3 版方案](../../../knowledge-data/packages/solution.p2m-manufacturing.v3.json)

| 行业 | 必选系统与权威结果 | 推荐系统 | 可选及需另行验收 |
| --- | --- | --- | --- |
| 汽车交易与营销 | 车型与试驾资源、门店排程、CRM 线索。门店决定预约确认和到店结果，CRM 持有后续归属 | 营销获客、询价报价、订购收款、车主客服 | 渠道 CPS、金融、保险、车辆交付、车主权益、售后维保。按品牌直营、经销合同和真实凭证深化 |
| 本地生活服务 | 门店与商品、预约、券行及核销。预约系统持有时段，渠道凭证确认券状态 | 订单支付、退款、客服、核销经营对账 | 拼团、评价、即时配送或餐饮点单。按实际服务模式及渠道合同选用 |
| 连锁零售 | 商品、总部要货、跨店调拨、门店点收及自提。库存依据合格实收，履约依据顾客的自提承诺 | POS、购买订单、支付、会员、门店经营和结算 | 渠道推广、餐饮经营、离线收银、加盟配销及跨法人账期。后续按经营主体和地区分别验证 |

## 汽车从意向到报价交接

直营可由同一品牌接收意向并安排体验，经销模式需明确线索授权、门店归属与报价责任。车型定义、车型配置、车源和具体试驾车有独立身份。运营从车型及门店上架，接广告、内容或推荐获客，按门店资源确认试驾。试驾完成后才按本次授权把有效意向交给 CRM。第二阶段接报价修订、订单和授权收款，按真实车辆或交车回执核交付。第三阶段按合同处理车主权益、维保和佣金。

C 端从「汽车选购／预约试驾／门店与时段」筛车型、配置和门店，再查看明确的预约状态。经销顾问从「门店销售／试驾排程／资源与到店」核具体车辆与接待人。原试驾车停用时核顾客同意和新资源，重传与迟到回执继续追原业务键。经营上分列线索、预约、到店、实际试驾和成交。构拟 20 次到店中 16 次完成，试驾完成率 80%。研发在同一时段只有一份有效占用、改约释放旧占用及退权历史读取三个边界做验收。 [汽车知识及岗位原型](../../../knowledge-data/automotive-test-drive/README.md) · [汽车精确方案包](../../../knowledge-data/packages/solution.automotive-test-drive.json)

Tesla 中国提供直营门店试驾预约及占用变化反馈。Salesforce Automotive Cloud 的经销对象区分车型定义、车辆和排程资源。OCA 的固定提交用于核实资源组合及可用时段检查。采购价格、行驶资格、保险和渠道归因以实际有权材料再核。 [Tesla 试驾](https://www.tesla.cn/drive?lat=40.120346&lng=116.56844&selectedStore=25899) · [Salesforce 汽车对象](https://developer.salesforce.com/docs/industries/automotive-cloud/guide/automotive-objects.html)

## 本地生活从预约到渠道对账

平台可向消费者销售到店服务，服务商也可为自营门店提供预约、收银和验券接入。店铺负责人确认门店与可服务范围，客服处理改约纠纷，核销岗和财务查对应的实际回执。先上线门店服务商品、日历与预约、验券和异常恢复，再接原订单的退款与核销对账。即时配送、桌台经营和评价按场景建设并采用独立状态。

C 端从「本地服务／我的订单／预约到店」选择门店和时段。门店从「服务履约／到店处理／验券台」查订单、券行、门店范围和当前权威状态。账务从「经营对账／到店流水／差异管理」读核销和撤销，单独查资金归属。构拟同单两张券，一张超时后读回一次有效核销，另一张误核并撤回，期末净一张有效。运营按实际到店窗口复算净核销率，研发验跨店拒绝、结果未知、误核时限及资金不能被扫码结果替代。 [本地生活知识及岗位原型](../../../knowledge-data/local-life-reservation-redemption/README.md) · [本地生活精确方案包](../../../knowledge-data/packages/solution.local-life-reservation-redemption.json)

抖音平台码与商家三方码的验券准备路径不同，撤销以原核销凭证和适用时限核对。Square Bookings 以服务、地点与人员查时段。OCA 的排程实现说明预约可确认资源覆盖，与渠道券核销保持两条证据链。 [抖音验券](https://partner.open-douyin.com/docs/resource/zh-CN/local-life/develop/OpenAPI/general-capabilities/life.capacity.fulfilment/certificate.verify) · [Square 时段查询](https://developer.squareup.com/reference/square/bookings-api/search-availability)

## 连锁零售从要货到顾客自提

总部管理商品、门店、价格和补货，直营及加盟分别界定库存归属、配销、结算和经营权限。先接门店主档、可发与在途、调拨审批、行级点收。再接门店 POS、线上订单自提、会员与支付。加盟配销、跨法人结算、冷链、餐饮点单和离线收银保留专项取证。

总部从「门店运营／补货计划／要货及分配」查可发量和现有承诺。目的店从「门店库存／调拨收货／差异点收」按原发运处理合格、隔离和不足。顾客从「我的订单／门店自提／自提进度」查自己的可提行。构拟发运 10 件、7 件合格、1 件隔离、2 件少到，合格到店率 70%。验收重复扫码、跨店查证、在途不得直接承诺自提和缺货改期。 [零售知识及岗位原型](../../../knowledge-data/chain-retail-store-transfer/README.md) · [零售精确方案包](../../../knowledge-data/packages/solution.retail-store-transfer.json)

有赞区分普通店间运输在途和快速调拨。Shopify POS 的门店收发与后台建单分开，操作依套餐和授权。固定提交的 ERPNext 在途处理以原发运和后续入库关联。 [有赞调拨](https://help.youzan.com/displaylist/detail_5_5-2-33709) · [Shopify POS 调拨](https://help.shopify.com/en/manual/sell-in-person/shopify-pos/inventory-management/fulfilling-and-receiving-transfers) · [ERPNext 在途说明](https://docs.frappe.io/erpnext/how-to-manage-material-transfers-and-goods-in-transit)

## 餐饮从开台到收款

适用于单一经营主体的堂食先吃后付。总部可维护菜品规格、门店菜单与生效版本，前厅接待并受理扫码或代客点单，档口确认制作或取消，领班审核减免，收银核权威到账。必选桌台会话、菜单、点单、后厨任务、账单及支付。门店经营资格、预约券和库存按经营场景接入。交付顺序为菜单及开台、分批点单和后厨回执、退改及结账。外卖、预订排队、共桌分账及加盟各自取证。

构拟 T06 共五份菜品，其中一份茶尚未制作且确认取消，另一份已做并获批免单。原价 100 元，应收 80 元。运营复算已派发菜品取消率为 20%，研发核同键重传、原桌会话、防止重复出餐和未知支付期间关台。 [岗位原型及验收](../../../knowledge-data/restaurant-table-service/README.md) · [餐饮精确方案包](../../../knowledge-data/packages/solution.restaurant-table-service.json)

有赞 2025-08-07 的帮助文档验证 HD 6.33.0 的扫码加餐、收银同步与加餐打印配置。Square 美国帮助核对未结账单的取消、免单及原因。Odoo 19.0 社区版固定提交核读并桌合并行、厨房准备历史和旧桌识别。来源均为公开原文，产品界面只给官方定位，仓库内容采用编辑释义和构拟原型。 [有赞扫码加餐](https://help.youzan.com/displaylist/detail_5_5-2-54380) · [Square 未结账单](https://squareup.com/help/us/en/article/8166-comp-void-and-reassign-checks-with-square-for-restaurants) · [Odoo 并桌实现](https://github.com/odoo/odoo/blob/db70cb108c4f57f264867b6f90949df4470b6d6b/addons/pos_restaurant/static/src/app/services/pos_store.js#L173-L244)

## 教育培训从排课到课时核销

适用于单校区的成人技能小班预付课时。教务维护班级、教师与场地，任课教师基于实际授课点名，学员查看个人课表与课时余额。账务岗持有逐人课消及更正回执，财务查原收费和退款。先交付班级、课次和资源；随后接逐人出勤、课包和原凭证重试；最后办理冲回、退款交接与经营报表。招生 CRM、排课资源复用和多校区按实际模式引入。

构拟 C05 调课后，A 实到扣 2 课时，B 准假未扣，C 的原扣 2 课时在教务更正后冲回。C 原购 10 课时且另有已用 2 课时，余额由 6 恢复为 8。本课次净课消为 2，退款由原收费及合同独立确认。研发验调课修订、重复点名、冲回仅一次及教师无权更改支付。 [岗位原型及验收](../../../knowledge-data/education-training-lesson-credits/README.md) · [教育培训精确方案包](../../../knowledge-data/packages/solution.education-lesson-credits.json)

校管家智校 V10.3.7 的点名表区分出勤、计费和实际课消量，跨课程查课消明细。TutorCruncher 在线帮助中的多人课程允许缺勤收费和缺勤免收，单人课程在课次层办理取消。固定 Moodle Attendance 实现按课次与学员查询及更新原记录，课消模型为方案设计。图像与界面仅保留公开出处，实际成人培训合同、监管资金及退款义务继续取证。 [校管家课消字段](https://wiki.xiaogj.com/docs/zhi-xiao-V10-3-7-sheng-ji-shuo-ming-0123) · [TutorCruncher 出勤](https://help.tutorcruncher.com/en/articles/14183041-marking-lesson-attendance) · [Moodle Attendance 原记录实现](https://github.com/danmarsden/moodle-mod_attendance/blob/52e824fb9eff4f54f52f721d8cef6083599fd7bc/classes/structure.php#L819-L845)

## 旅游住宿从报价确认到取消退款

适用于单一渠道接入单家住宿供应商的单币种预付订单。旅客按酒店、房型、价格计划和间夜确认实时报价与适用政策。渠道订单运营以供应商回执确认预订，提交超时期间从原单查证。售后收到取消确认后分别展示预订状态和退款状态。财务凭原收款、退款号及到账结果对账。建议先交付核价和确认，再接取消、原路退款及差异队列。机酒组合、改签、到店无房赔付和跨币种结算继续取证。 [岗位路径、图与构拟验收](../../../knowledge-data/travel-accommodation-booking/README.md) · [住宿精确方案包](../../../knowledge-data/packages/solution.travel-accommodation-booking.json)

美团直连 FAQ 记录非即时房态确认及其轮询场景，同一多间夜订单按该接入模式办理整单取消。Booking.com Demand API 在查房、预览和订单详情逐步返回取消规则及费用。QloApps v1.7.0 的退款后台以退办明细登记金额、资金方式及交易号，整单状态取明细完成结果。三个实现观察分别保留接入模式、API 政策和代码位置。供应商合同、扣费、税项与实际支付责任仍需现场核验。 [美团酒店直连](https://openplatform-hotel.meituan.com/portal/faq) · [Booking.com 取消政策](https://developers.booking.com/demand/docs/orders-api/cancellation-policies) · [QloApps v1.7.0 退款实现](https://github.com/Qloapps/QloApps/blob/f768898c20c43cb0733a6099e390e5be71631393/modules/hotelreservationsystem/controllers/admin/AdminOrderRefundRequestsController.php#L363-L550)

## 产品入口

从「业务地图 → 行业解决方案」查所选探索发行的方案。进入核心系统可看商用范围、操作手册、菜单原型、流程、规则、指标、验收与上下游，管理员可在同一发行预览并导出系统知识包。系统规划和 MCP 继续消费相同的精确知识与依赖。R73 有汽车、本地生活和连锁零售，R74 增加餐饮，R75 增加教育培训，R76 增加旅游住宿。
