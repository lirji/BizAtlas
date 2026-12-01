package bizatlas;

import java.util.*;
import java.util.regex.Pattern;

import static bizatlas.AtlasRead.number;
import static bizatlas.AtlasRead.string;
import static bizatlas.ProjectPlans.Decision.*;
import static bizatlas.SeedData.*;

/** 从固定发行的可读模块和关系推导研究选型，用户输入始终保留在当前服务内。 */
final class ProjectAdvisor {
    private static final int MAX_RESULTS = 12;
    private static final Pattern CLAUSES = Pattern.compile("[，,。；;！？\r\n]+");
    private static final Pattern EXCLUSION = Pattern.compile("不需要|不包含|不支持|不考虑|无需|不做|排除|不含|不接入");
    private static final String RETRIEVAL_MODULE = "module.discovery.retrieval";
    private static final String RETRIEVAL_SHORT_TERM = "召回";
    private static final Map<String, List<String>> ALIASES = Map.ofEntries(
            Map.entry("module.ecommerce.merchant", List.of("多商家", "多卖家", "商户入驻")),
            Map.entry("module.ecommerce.store", List.of("多商家", "多门店", "独立店铺")),
            Map.entry("module.ecommerce.catalog", List.of("商品", "虚拟商品", "商品上架")),
            Map.entry("module.ecommerce.order", List.of("下单", "交易订单", "电商系统")),
            Map.entry("module.ecommerce.inventory", List.of("实物库存", "库存预占")),
            Map.entry("module.ecommerce.payment", List.of("收款", "支付回执", "电商系统")),
            Map.entry("module.ecommerce.after-sale", List.of("部分退款", "退货", "售后")),
            Map.entry("module.marketing.benefit-center", List.of("虚拟商品", "虚拟权益", "发放权益")),
            Map.entry("module.marketing.campaign-center", List.of("营销活动", "活动运营")),
            Map.entry("module.discovery.campaign", List.of("广告投放", "广告计划")),
            Map.entry("module.discovery.creative", List.of("创意审核", "广告创意")),
            Map.entry("module.discovery.budget-bid", List.of("预算出价", "广告扣费")),
            Map.entry(RETRIEVAL_MODULE, List.of(RETRIEVAL_SHORT_TERM, "检索召回", "搜索召回", "多路召回")),
            Map.entry("module.wms.receiving", List.of("仓库收货", "仓储入库", "到货质检", "wms")),
            Map.entry("module.wms.outbound", List.of("仓库出库", "WMS 出库", "波次拣货", "装车交接")),
            Map.entry("module.erp.procure-pay", List.of("三单匹配", "采购应付", "发票匹配", "erp")),
            Map.entry("module.crm.quotation-contract", List.of("企业报价", "合同报价", "签约版本")),
            Map.entry("module.erp.sales", List.of("账期销售", "企业销售订单", "分批交付")),
            Map.entry("module.erp.production-planning", List.of("主生产计划", "生产排程", "mrp", "物料齐套")),
            Map.entry("module.manufacturing.shop-floor", List.of("mes", "生产报工", "工序工单", "在制品")),
            Map.entry("module.manufacturing.quality-disposition", List.of("qms", "制造质检", "返工复检", "质量追溯")),
            Map.entry("module.erp.operating-map", List.of("ERP 全景", "企业资源管理", "ERP 基础资料")),
            Map.entry("module.finance.customer-receivables", List.of("应收确认", "客户收款", "预收款", "收款核销", "客户对账")),
            Map.entry("module.finance.period-close", List.of("财务月结", "记录到报告", "账期锁定", "总账试算")),
            Map.entry("module.finance.supplier-payment-bank-reconciliation", List.of("供应商付款", "应付付款", "银行对账", "银行流水勾对")),
            Map.entry("module.tms.shipment-and-freight", List.of("tms", "分批签收", "承运商对账", "运费对账", "拒收退运")),
            Map.entry("module.scm.transfer", List.of("跨仓调拨", "仓间调拨", "在途短少", "scm")),
            Map.entry("module.srm.qualification", List.of("供应商准入", "资质到期", "供应商资格", "srm")),
            Map.entry("module.oa.expense-approval", List.of("费用审批", "差旅审批", "审批委派", "oa")),
            Map.entry("module.oa.parallel-approval", List.of("并行会签", "流程版本", "审批加签")),
            Map.entry("module.b-end.approval-routing", List.of("审批转派", "审批撤回", "审批并发")),
            Map.entry("module.saas.tenant-service", List.of("企业租户", "多租户", "租户开通", "企业席位")),
            Map.entry("module.saas.customer-operations", List.of("客户成功", "试用转化", "应用市场")),
            Map.entry("module.commercialization.metering", List.of("席位计费", "混合计费", "用量计费")),
            Map.entry("module.commercialization.subscription", List.of("试用转付费", "续费与取消", "订阅变更")));

    record Evidence(AtlasRead.Ref ref, String title) {}
    record Candidate(ProjectPlans.Choice choice, String title, String scope, List<String> matched, List<Evidence> evidence, List<String> gaps) {}
    record Dependency(Evidence source, Evidence target, List<ProjectPlans.Choice> candidates, String reason,
                      String strength, Object conditions, boolean conflictsWithScope) {}
    record Advice(long release, List<Candidate> candidates, List<Dependency> dependencies, List<String> excluded) {}
    private record Module(String topic, String key, String title, String scope, List<Map<String, Object>> members, List<String> gaps) {
        ProjectPlans.Choice choice(ProjectPlans.Decision decision) { return new ProjectPlans.Choice(topic, key, decision); }
        List<String> vocabulary() {
            var words = new LinkedHashSet<>(ALIASES.getOrDefault(key, List.of()));
            words.add(title);
            return List.copyOf(words);
        }

        /** 保留独立搜索短词，避免把商品召回或召回老客当成搜索选型。 */
        boolean matches(List<String> clauses, String term) {
            return RETRIEVAL_MODULE.equals(key) && RETRIEVAL_SHORT_TERM.equals(term)
                    ? clauses.stream().map(String::strip).anyMatch(term::equals) : mentions(clauses, term);
        }
    }

    private ProjectAdvisor() {}

    static Advice recommend(AtlasRead.View view, long release, ProjectPlans.Brief brief) {
        var modules = modules(view);
        var positive = new ArrayList<String>();
        var negative = new ArrayList<String>();
        String premise = String.join("，", brief.goal(), brief.background(), brief.industry(), brief.mode(), brief.terminal(), brief.role());
        for (String clause : CLAUSES.split(premise.toLowerCase(Locale.ROOT))) {
            var exclusion = EXCLUSION.matcher(clause);
            if (exclusion.find()) {
                positive.add(clause.substring(0, exclusion.start()));
                negative.add(clause.substring(exclusion.end()));
            } else {
                positive.add(clause);
            }
        }
        var excluded = new LinkedHashSet<String>();
        var matched = new ArrayList<Candidate>();
        for (Module module : modules) {
            var terms = module.vocabulary().stream().filter(term -> module.matches(positive, term)).toList();
            boolean mentionsExclusion = module.vocabulary().stream().anyMatch(term -> module.matches(negative, term));
            if (terms.isEmpty()) {
                if (mentionsExclusion) excluded.add(module.key());
                continue;
            }
            var gaps = new ArrayList<>(module.gaps());
            if (mentionsExclusion) gaps.add("需求同时提及纳入与排除的对象，请核对具体适用范围");
            var evidence = module.members().stream()
                    .sorted(Comparator.comparing(card -> !"CAPABILITY".equals(card.get("type"))))
                    .limit(3).map(card -> evidence(view, card)).toList();
            var decision = mentionsExclusion ? UNCONFIRMED : classify(module, positive, terms);
            matched.add(new Candidate(module.choice(decision), module.title(), module.scope(), terms, evidence, gaps));
        }
        matched.sort(Comparator.<Candidate>comparingInt(item -> item.matched().size()).reversed().thenComparing(Candidate::title));
        var top = matched.stream().limit(MAX_RESULTS).toList();
        var active = new HashSet<String>();
        brief.systems().forEach(choice -> active.add(choice.module()));
        top.forEach(candidate -> active.add(candidate.choice().module()));
        var dependencies = dependencies(view, modules, active, excluded);
        return new Advice(release, top, dependencies, modules.stream().filter(m -> excluded.contains(m.key())).map(Module::title).toList());
    }

    private static ProjectPlans.Decision classify(Module module, List<String> clauses, List<String> matches) {
        var related = clauses.stream().filter(clause -> matches.stream().anyMatch(term -> module.matches(List.of(clause), term))).toList();
        if (related.stream().anyMatch(clause -> clause.contains("必须") || clause.contains("必选"))) return REQUIRED;
        if (related.stream().anyMatch(clause -> clause.contains("可选") || clause.contains("以后再做"))) return OPTIONAL;
        return RECOMMENDED;
    }

    private static boolean mentions(List<String> clauses, String label) {
        String term = label.toLowerCase(Locale.ROOT);
        if (term.matches("[a-z0-9]+")) {
            var token = Pattern.compile("(?<![a-z0-9])" + Pattern.quote(term) + "(?![a-z0-9])");
            return clauses.stream().anyMatch(clause -> token.matcher(clause).find());
        }
        return clauses.stream().anyMatch(clause -> clause.contains(term));
    }

    private static List<Module> modules(AtlasRead.View view) {
        var modules = new ArrayList<Module>();
        for (var topic : fields(view.catalog().path("topics"))) {
            for (var group : topic.getValue().path("moduleGroups")) {
                for (var module : group.path("modules")) {
                    var members = new ArrayList<Map<String, Object>>();
                    for (var ref : module.path("refs")) {
                        var member = view.byExactRef(ref.asText());
                        if (member != null) members.add(member);
                    }
                    if (!members.isEmpty()) {
                        var gaps = new ArrayList<String>();
                        module.path("gaps").forEach(gap -> gaps.add(gap.asText()));
                        modules.add(new Module(topic.getKey(), t(module, "key"), t(module, "title"), module.path("definition").asText(""), members, gaps));
                    }
                }
            }
        }
        return modules;
    }

    private static List<Dependency> dependencies(AtlasRead.View view, List<Module> modules, Set<String> active, Set<String> excluded) {
        var membership = new HashMap<Long, List<Module>>();
        modules.forEach(module -> module.members().forEach(card ->
                membership.computeIfAbsent(number(card, "vid"), ignored -> new ArrayList<>()).add(module)));
        var deps = new ArrayList<Dependency>();
        for (var edge : view.edges()) {
            if (!"REQUIRES".equals(edge.get("type"))) continue;
            long from = number(edge, "sourceVid");
            long to = number(edge, "targetVid");
            boolean inScope = membership.getOrDefault(from, List.of()).stream().anyMatch(m -> active.contains(m.key()));
            if (!inScope) continue;
            var targets = membership.getOrDefault(to, List.of());
            // 已选系统内部的关系仍在系统详情可见。此处提示尚无覆盖的跨系统依赖。
            if (targets.isEmpty() || targets.stream().anyMatch(m -> active.contains(m.key()) && !excluded.contains(m.key()))) continue;
            var source = view.index().get(from);
            var target = view.index().get(to);
            if (source == null || target == null) continue;
            boolean excludedTarget = targets.stream().allMatch(m -> excluded.contains(m.key()));
            var choices = targets.stream().filter(m -> !excluded.contains(m.key())).map(m -> m.choice(UNCONFIRMED)).toList();
            Object conditions = edge.get("conditions") == null ? null : view.decode(edge.get("conditions"));
            deps.add(new Dependency(evidence(view, source), evidence(view, target), choices, string(edge, "reason"),
                    string(edge, "strength"), conditions, excludedTarget));
        }
        // 显式排除造成的冲突优先，其次显示强依赖。弱依赖及适用条件始终保留。
        deps.sort(Comparator.comparing((Dependency edge) -> !edge.conflictsWithScope()).thenComparing(edge -> !"HARD".equals(edge.strength())));
        return deps.stream().limit(MAX_RESULTS).toList();
    }

    private static Evidence evidence(AtlasRead.View view, Map<String, Object> card) {
        return new Evidence(view.ref(card), string(card, "title"));
    }
}
