# HRM 考勤更正与薪资期次回执

R68 已交付员工异动与离职交接。此次研究将雇佣关系和有效修订延伸到单法人、单班次、以考勤计薪天数的更正任务。员工提交漏卡或出勤状态异常，考勤岗处理与已批请假、班次及假日的冲突，薪资岗按期次核对采用结果。是否已采用以薪资系统回执为准。 [H2R 任务池](../DELIVERY_PLAN.md#企业经营的六条端到端链路) · [R68 人事异动](../../../../knowledge-data/hrm-employee-transition/README.md)

## 产品证据与适用差异

2026-12-02 初读，12-10 编写 R82 时再次实读三款产品、七个公开定位。飞书帮助的正文通过公开 HTML 取得。Microsoft Learn 本次可读正文各节。Frappe HR 源码固定到 version-15 的 `6017e0276fa59e904c1eaaee8f29e403fb7e5e85`，源码适用 GPL-3.0。Frappe 在线帮助单独记录，按当前网页理解。公开帮助和源码均以释义及定位回链引用，原界面、原图、代码及商标按各权利人许可。授权租户的配置、接口和薪资回执继续待核。 [固定提交许可](https://github.com/frappe/hrms/blob/6017e0276fa59e904c1eaaee8f29e403fb7e5e85/license.txt)

| 产品 | 已读操作或实现 | 对本批设计的影响 |
| --- | --- | --- |
| 飞书假勤 | 帮助中心允许员工从假勤应用处理漏打卡或相应异常，确认异常日和补卡时间后填写事由。提交后实际结果反映到原打卡条目。管理端可按考勤组设异常类型、时限、次数和周期。员工向导称由考勤组管理员审批，管理向导列出默认直属上级及可配置流程；两条帮助对具体审批主体描述不同，实际从租户配置取得。 [员工补卡](https://www.feishu.cn/hc/zh-CN/articles/360049067423-%E6%8F%90%E4%BA%A4%E8%A1%A5%E5%8D%A1%E7%94%B3%E8%AF%B7) · [考勤组设置](https://www.feishu.cn/hc/zh-CN/articles/638105148558-%E7%AE%A1%E7%90%86%E5%91%98%E8%AE%BE%E7%BD%AE%E8%A1%A5%E5%8D%A1%E8%A7%84%E5%88%99) | 在异常详情展示当前班次和组规则，提交后同时显示审批结果与打卡结果。按实际配置解析审批人、可办理期限和状态。 |
| Frappe HR 更正 | 从 Shift & Attendance 的 Attendance Request 选择员工、日期、班次、理由及半天。保存时预览逐日新建、覆盖及跳过，获授权后提交可查关联的 Attendance。外勤请求改日级考勤，不生成原始打卡记录。请假的另一半有独立处理条件。 [操作与半天处理](https://docs.frappe.io/hr/attendance-request#request-a-half-day) · [产生考勤记录](https://github.com/frappe/hrms/blob/6017e0276fa59e904c1eaaee8f29e403fb7e5e85/hrms/hr/doctype/attendance_request/attendance_request.py#L193-L274) · [假日与请假判定](https://github.com/frappe/hrms/blob/6017e0276fa59e904c1eaaee8f29e403fb7e5e85/hrms/hr/doctype/attendance_request/attendance_request.py#L276-L322) | 将原打卡、班次、日级结果和更正决定分别回读。固定提交的查询可能选中无班次旧记录，更新时可补入班次。公开帮助的同班次说明与固定实现有出入，实际导入前按安装版本和旧数据复验。取消请求会取消关联记录，已有考勤被修改后也不会自动恢复先前状态。 [无班次旧记录匹配](https://github.com/frappe/hrms/blob/6017e0276fa59e904c1eaaee8f29e403fb7e5e85/hrms/hr/doctype/attendance_request/attendance_request.py#L324-L341) |
| Frappe HR 计薪 | Payroll Settings 选择按考勤或请假计算工作日。Salary Slip 使用员工、适用薪资结构和起止日期。使用考勤时会按已提交记录和适用设置处理缺勤、半天及无记录。节假日和雇佣起止限制有效计薪区间。 [请假与计薪天数](https://docs.frappe.io/hr/leave-management/help-articles/leave-calculation-in-salary-slip) · [固定计算、雇佣期与假日实现](https://raw.githubusercontent.com/frappe/hrms/6017e0276fa59e904c1eaaee8f29e403fb7e5e85/hrms/payroll/doctype/salary_slip/salary_slip.py#L461-L657) | 期次复核要展示本次计薪模式、日历、扣减类别及修订差异。按请假计算的企业不一定因补卡增加计薪天数。 |
| Dynamics 365 Human Resources | 在 Calculate 选日期、班组及员工，以专用 Missing clock-out 操作补签退，由原打卡记录决定上下班状态。计算后清错误，Approve 页面处理审批及转送，可按员工或审批组执行。转送后在时期薪资数据导出前可撤销，随转送写入项目或生产单的相关交易按产品处理抵销。 [更正、审批、转送及撤销](https://learn.microsoft.com/en-us/dynamics365/human-resources/hr-about-calculate-approve-transfer-registrations) | 单列更正、计算、审批、转送及薪资采纳。导出和正式锁定后依下游权限与回执处理；不得把转送成功解释成已发薪。 |

飞书先解决成员的具体打卡结果，Frappe HR 的日级 Attendance 更正可供某些计薪设置使用，Dynamics 365 显式区分报工原始层和面向薪资的转送。它们的修订单位和撤销窗口不同。BizAtlas 候选流程将审批决定和各系统实际处理结果各自关联到原请求。

## 权威对象与岗位办理

以下为设计候选。自然人有多个雇佣关系时，先按法人及雇佣关系锁定指定班次。原打卡用来源 ID 识别，修订后的考勤结果绑定工作日、班次及有效版本。已批准假别和半天范围由请假记录决定。薪资采用的修订、期次、处理状态及后续冲正由有权薪资岗从原系统回查。

| 角色与入口 | 页面字段与操作 | 完成或异常反馈 |
| --- | --- | --- |
| 员工 · 假勤 / 我的异常 / 更正申请 | 本人所属法人及雇佣关系、班次日期和时区、异常方向、原记录、建议处理时段、理由与必要凭证。预览与已批假重叠范围及允许更正的窗口，再提交。 | 同一原请求重试只回原编号。已有在途申请跳到原单，已通过显示考勤回写状态。因规则或时间窗阻塞时提示适用原因和可办的联系入口。 |
| 考勤经办 · 假勤 / 更正队列 / 合并检查 | 团队或法人、班次版本、原与拟议出勤、已批请假的适用日期及半天、当前决定及回写行。按影响范围处理批准、拒绝及资料缺失。 | 已批准但考勤写入未知时用原键查询，不把任务结束当成考勤修改成功。同一班次有冲突修订时读取当前版本，保留旧值及原回执。经办可见必要的请假状态和区间，敏感附件按专门授权。 |
| 薪资复核 · 薪资 / 本期待核 / 考勤更正对账 | 法人、雇佣关系、期次、窗口状态、旧/新考勤修订、计薪模式、计薪天数差值、原导出和下游采用回执。锁定前重算受影响人，已导出先查是否采用。 | 明确已接收、拒绝或未知。已锁定或实际已支付的期次遵循企业正式更正流程，差额提交给有权薪资岗；保留原发薪及调整凭证。 |

雇佣关系和法人范围沿用 `model.hrm.transition-receipts@1`。主管、HR 与执行方按对象限定可见性的设计沿用 `access.hrm.transition-boundaries@1`，薪资列及附件单独授权。OA 的原流程证据沿用 `rule.oa.approval-not-completion@1` 的决定与执行分离思路。 [人事关系和权限](../../../../knowledge-data/hrm-employee-transition/README.md) · [OA 批准与实际执行](../../../../knowledge-data/oa-parallel-approval/batch.json)

## 构拟算例 AC-116

同一法人下员工 E-26 整期在职，合同适用考勤计薪，该期已确认有 22 个工作日。原考勤版本 A3 中有一日批准无薪假，另一个工作日上午正常、下午为 0.5 日缺勤。核对外勤证明及当日班次后，只将后一个工作日的下午更正为出勤。0.5 日缺勤扣减和值班日历均为本算例设定。

| 阶段或反例 | 计薪日与业务回执 |
| --- | --- |
| 当前期打开，考勤仍为 A3 | `22 − 1 − 0.5 = 20.5` 日。独立的无薪假扣减 1 日。 |
| 更正审批通过，考勤 A4 写入成功且薪资采用 | `22 − 1 = 21` 日，差值 `+0.5` 日。当前薪资期保留 A3、A4、采用确认及计算差异。 |
| 重复发送同一更正与修订 | 已有采用回执即由原键返回。计薪保持 21 日。 |
| 只收到审批或接口超时 | 回查原工作日和修订。仍保留待核，不出具期次采用成功或重复提交。 |
| 原班次同时有全日已批准请假 | 更正请求转请假复核，保留原有效假别。未获得有权更正前，禁止覆盖。 |
| 薪资期已锁定且 A3 已采用 | 期次快照保持 20.5 日，登记 `+0.5` 日影响供有权岗审核。正式处理期次和对员工的计薪回执以企业授权结果为准。 |

后续领域核验需要获授权的脱敏补卡原回执、夜班跨日归属、实际请假和考勤冲突规则、期次锁定及退回政策、薪资差额审批和工单可见范围。本研究的覆盖止于计薪日和处理回执，现金实付、税费、地区劳动政策与离职结算另依据真实制度处理。

## R82 编写与存量复核

新卡按三岗动作编排，能力图连接有效雇佣关系、考勤日级修订和期次采用。来源对照卡声明逐项 E1，业务规则、岗位页面和 AC-116 的模拟数据保持候选。三份设计原型分别包含员工异常、考勤复核队列和薪资期次对账。构拟跨岗流程、对账比较表、组织授权与出口限制沿用项目的结构化资产。 [候选批次](../../../../knowledge-data/hrm-attendance-correction/README.md)

R81 的员工异动模块已有 18 项复核保留、1 项深化。逐项核对本批复用的雇佣关系、跨法人授权和 OA 审批语义，确认批准、各系统执行和业务结果各自留据。R82 继续使用这些精确引用，旧卡的复用不改变其存量计数。 [R81 员工异动基线](../../../../knowledge-data/hrm-employee-transition/README.md)

同时核对 B 端通用工作台和导入导出的五项待复核存量。原导入场景已经区分成功行、校验失败行和结果未知，能力与重试功能都限定原批和当前授权。原迟到回执场景覆盖承运业务键、补证责任及源系统权威。原列表导出行为覆盖对象、列及领取时的授权复查。再次实读 Shopify 帮助，订单和商品批量导出保留为可选交付方式的 E1 观察。领取时重校验属于 BizAtlas 的设计建议。五项原稿保留，逐项复核意见进入 R82 教学资产。 [导入局部恢复](../../../../knowledge-data/fulfillment-and-import-recovery/README.md) · [跨岗异常巡检](../../../../knowledge-data/operations-exception-inspection/README.md) · [订单导出](https://help.shopify.com/en/manual/fulfillment/managing-orders/exporting-orders) · [商品导出](https://help.shopify.com/en/manual/products/import-export/export-products)
