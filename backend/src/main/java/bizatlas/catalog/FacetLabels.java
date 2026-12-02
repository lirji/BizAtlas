package bizatlas.catalog;

import java.util.Map;

/** 收敛种子词表中的展示名，稳定代码仍以原始词表为准。 */
public final class FacetLabels {
    private static final Map<String, String> LABELS = Map.ofEntries(
            Map.entry("terminal.ops", "运营后台"), Map.entry("terminal.merchant", "商家端"),
            Map.entry("terminal.consumer", "消费者端"), Map.entry("terminal.api", "开放接口"), Map.entry("terminal.service", "服务端"),
            Map.entry("role.reviewer", "审核人员"), Map.entry("role.operator", "运营人员"), Map.entry("role.merchant", "商家"),
            Map.entry("role.consumer", "消费者"), Map.entry("role.integration", "集成人员"),
            Map.entry("mode.marketplace", "多商家平台"), Map.entry("mode.retail", "自营零售"),
            Map.entry("mode.subscription", "订阅"), Map.entry("mode.commission", "佣金"), Map.entry("mode.advertising", "广告"),
            Map.entry("industry.retail", "零售"), Map.entry("industry.local-services", "本地生活"),
            Map.entry("industry.healthcare", "医疗健康"), Map.entry("industry.manufacturing", "制造业"));
    private FacetLabels() {}
    public static String label(String code) { return LABELS.getOrDefault(code, code); }
}
