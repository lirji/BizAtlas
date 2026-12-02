package bizatlas.catalog;

import java.util.List;
import java.util.Map;

/** 助手与规划共用业务术语，命中目标仍须存在于本次可读发行。 */
public final class BusinessVocabulary {
    private static final Map<String, List<String>> ALIASES = Map.ofEntries(
            Map.entry("module.ecommerce.merchant", List.of("多商家", "多卖家", "商户入驻", "商家退店", "店铺停业")),
            Map.entry("module.ecommerce.store", List.of("多商家", "多门店", "独立店铺", "店铺退出", "退店保证金", "店铺停业", "保证金退回", "暂停接单", "停接单", "商户停业")),
            Map.entry("module.ecommerce.catalog", List.of("商品", "虚拟商品", "商品上架")),
            Map.entry("module.ecommerce.order", List.of("下单", "交易订单", "电商系统")),
            Map.entry("module.ecommerce.inventory", List.of("实物库存", "库存预占")),
            Map.entry("module.ecommerce.payment", List.of("收款", "支付回执", "电商系统")),
            Map.entry("module.ecommerce.after-sale", List.of("售后与支付", "部分退款", "退货", "售后")),
            Map.entry("module.marketing.benefit-center", List.of("虚拟商品", "虚拟权益", "发放权益")),
            Map.entry("module.marketing.campaign-center", List.of("营销活动", "活动运营")),
            Map.entry("module.discovery.campaign", List.of("广告投放", "广告计划")),
            Map.entry("module.discovery.creative", List.of("创意审核", "广告创意")),
            Map.entry("module.discovery.budget-bid", List.of("预算出价", "广告扣费")),
            Map.entry("module.discovery.retrieval", List.of("召回", "检索召回", "搜索召回", "多路召回")),
            Map.entry("module.wms.receiving", List.of("仓库收货", "仓储入库", "到货质检", "收货月台", "质量隔离", "送货单", "到货短收", "wms")),
            Map.entry("module.wms.outbound", List.of("wms波次与装车", "仓库出库", "WMS 出库", "波次拣货", "装车交接")),
            Map.entry("module.erp.procure-pay", List.of("erp采购到应付", "三单匹配", "采购应付", "发票匹配", "erp")),
            Map.entry("module.crm.quotation-contract", List.of("企业报价至销售订单", "企业报价", "合同报价", "签约版本", "商务报价", "报价版本")),
            Map.entry("module.erp.sales", List.of("账期销售", "企业销售订单", "分批交付")),
            Map.entry("module.erp.production-planning", List.of("主生产计划", "生产排程", "mrp", "物料齐套")),
            Map.entry("module.manufacturing.aps-scheduling", List.of("aps", "高级计划与排程", "有限产能排程", "车间改排")),
            Map.entry("module.manufacturing.plm-change", List.of("plm", "工程变更", "工程更改单", "设计发布", "bom生效")),
            Map.entry("module.manufacturing.eam-maintenance", List.of("eam", "设备维护", "设备维修工单", "维修复役", "维修直接成本")),
            Map.entry("module.ai-application-platform.release-operations", List.of("ai 应用平台", "模型调用日志", "应用发布版本", "估算调用成本", "模型尝试计量")),
            Map.entry("module.itsm.service-requests", List.of("itsm", "it 服务目录", "标准服务请求", "服务目录履约")),
            Map.entry("module.manufacturing.shop-floor", List.of("mes", "生产报工", "工序工单", "在制品")),
            Map.entry("module.manufacturing.quality-disposition", List.of("qms", "制造质检", "返工复检", "质量追溯", "生产批号", "批次谱系", "质检放行", "首件检验", "首件")),
            Map.entry("module.erp.operating-map", List.of("ERP 全景", "企业资源管理", "ERP 基础资料")),
            Map.entry("module.finance.customer-receivables", List.of("应收确认", "客户收款", "预收款", "收款核销", "客户对账")),
            Map.entry("module.finance.period-close", List.of("单主体管理月结", "财务月结", "记录到报告", "账期锁定", "总账试算")),
            Map.entry("module.finance.supplier-payment-bank-reconciliation", List.of("供应商付款", "应付付款", "银行对账", "银行流水勾对")),
            Map.entry("module.tms.shipment-and-freight", List.of("tms", "分批签收", "承运商对账", "运费对账", "拒收退运")),
            Map.entry("module.scm.transfer", List.of("供应链跨仓调拨", "跨仓调拨", "仓间调拨", "在途短少", "scm")),
            Map.entry("module.srm.qualification", List.of("供应商准入", "资质到期", "供应商资格", "srm")),
            Map.entry("module.oa.expense-approval", List.of("费用审批", "差旅审批", "审批委派", "oa")),
            Map.entry("module.oa.parallel-approval", List.of("并行会签", "流程版本", "审批加签")),
            Map.entry("module.b-end.approval-routing", List.of("审批转派与并发", "审批转派", "审批撤回", "审批并发")),
            Map.entry("module.saas.tenant-service", List.of("saas租户与订阅", "企业租户", "多租户", "租户开通", "企业席位")),
            Map.entry("module.saas.customer-operations", List.of("客户成功", "试用转化", "应用市场")),
            Map.entry("module.commercialization.metering", List.of("席位计费", "混合计费", "用量计费")),
            Map.entry("module.commercialization.subscription", List.of("试用转付费", "续费与取消", "订阅变更")),
            Map.entry("module.membership.onboarding", List.of("账号注册", "验证码登录", "注册登录系统", "短信验证", "短信码", "发码")),
            Map.entry("module.membership.account", List.of("会话恢复", "会话被撤销", "换绑手机号", "账户找回", "登录掉线")),
            Map.entry("module.marketing.coupon", List.of("满减券", "优惠券系统", "发券核销", "优惠券回补")),
            Map.entry("module.discovery.search-ops", List.of("搜索运营后台", "精确型号", "搜索干预", "站内搜索规则")),
            Map.entry("module.discovery.synonyms", List.of("同义词词表", "型号保护", "词表回滚")),
            Map.entry("module.discovery.delivery", List.of("广告投放平台", "广告定向", "投放停用", "地域投放", "停投回执", "多地区投放", "两地广告", "广告停投")),
            Map.entry("module.discovery.billing", List.of("广告投放平台", "无效计费", "广告账单", "无效流量冲回")),
            Map.entry("module.c-end.profile", List.of("我的账户", "我的订单和权益", "个人主页", "客服撤权")),
            Map.entry("module.c-end.notifications", List.of("消息通知", "消息中心", "旧邮件", "推送退款", "交易消息")),
            Map.entry("module.c-end.orders", List.of("消费者订单", "拆包订单", "顾客查单", "原订单进展")),
            Map.entry("module.marketing.new-users", List.of("首单增长", "新人增长", "首购转化", "首单权益", "新人券", "新客券")),
            Map.entry("module.marketing.task", List.of("新人增长", "成长打卡", "达标奖励", "任务领奖", "任务贡献")),
            Map.entry("module.marketing.invite", List.of("新人增长", "拉新裂变", "邀请有礼", "推荐好友", "邀请码", "邀请链接", "拉新链接", "邀新返利")),
            Map.entry("module.marketing.risk", List.of("新人增长", "活动反作弊", "资格风控")),
            Map.entry("module.marketing.analysis", List.of("新人增长", "首购增量", "营销效果")),
            Map.entry("module.membership.points", List.of("会员积分", "积分抵扣", "积分到期", "积分台账", "积分效期", "积分有效期", "积分延期")),
            Map.entry("module.membership.tier", List.of("会员中心", "会员等级", "保级降级", "会员分级")),
            Map.entry("module.membership.benefit", List.of("会员中心", "会员权益续发", "等级权益")),
            Map.entry("module.ecommerce.cart", List.of("购物车恢复", "失效商品", "重新结算")),
            Map.entry("module.b-end.exchange", List.of("后台导入导出", "批量导入", "导入失败行", "导入恢复")),
            Map.entry("module.commercialization.cps", List.of("cps", "cps佣金结算", "推广分佣", "带货佣金")),
            Map.entry("module.commercialization.cpa", List.of("cpa", "按行动计费", "有效线索计价", "行动价", "按转化付费")),
            Map.entry("module.commercialization.cpc", List.of("cpc", "点击计费")),
            Map.entry("module.commercialization.cpm", List.of("cpm", "千次展示计费")),
            Map.entry("module.commercialization.placement", List.of("广告资源位", "刊例排期", "广告库存预留")),
            Map.entry("module.commercialization.offer", List.of("新购价格", "套餐价格", "存量续费", "历史报价", "价格版本", "续期价格")),
            Map.entry("module.commercialization.revenue", List.of("期间收入", "递延收入", "经营收入")),
            Map.entry("module.open-platform.developer", List.of("开放平台接入", "开发者审核", "应用下架申诉")),
            Map.entry("module.open-platform.webhook", List.of("webhook", "webhook订阅交付", "回调重放", "乱序回执", "事件重新投递", "回调重试", "通知重投", "重发通知")),
            Map.entry("module.crm.leads", List.of("crm销售管理", "线索认领", "重复线索", "撞单")),
            Map.entry("module.erp.inventory", List.of("erp库存盘点", "库存盘点", "库存冻结时点", "实盘差异")),
            Map.entry("module.analytics.funnel", List.of("用户行为漏斗", "流失漏斗", "漏斗分析", "结算转化", "事件归窗")),
            Map.entry("module.automotive.test-drive", List.of("预约试驾", "试驾车辆", "车型体验", "经销商试驾")),
            Map.entry("module.local-life.reservation-redemption", List.of("到店服务", "到店核销", "服务预约", "团购验券", "撤销核销")),
            Map.entry("module.community.moderation", List.of("内容治理", "举报复核", "内容申诉", "举报人证据")));

    private static final Map<String, List<String>> BUSINESS_TERMS = Map.of(
            "收款到账", List.of("进账", "到账认领", "银行到款"),
            "客户应收与收款核销", List.of("客户欠款", "应收未收", "欠款"),
            "实际收货", List.of("供应商实到", "货物实到", "到仓实收"),
            "库存质检隔离", List.of("到货破包", "包装破损", "仓内隔离"),
            "复检和报工", List.of("首件测量", "首件未通过", "重报良品"),
            "通知送达回执", List.of("送达回条", "送达凭证", "通知送达凭据"));

    private BusinessVocabulary() {}

    /** 在自然问法未召回时补通用业务术语，精确关键词仍按原查询匹配。 */
    public static String supplement(String question) {
        var terms = BUSINESS_TERMS.entrySet().stream()
                .filter(entry -> entry.getValue().stream().anyMatch(question::contains))
                .map(Map.Entry::getKey).sorted().toList();
        return terms.isEmpty() ? question : question + " " + String.join(" ", terms);
    }

    /** 单个已知系统的别名供检索和规划共享。 */
    public static List<String> aliases(String module) {
        return ALIASES.getOrDefault(module, List.of());
    }
}
