package bizatlas.v2.authority.application;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import bizatlas.contract.error.ValidationException;
import bizatlas.v2.authority.domain.DesignReferenceErrorCode;
import bizatlas.v2.authority.domain.ExactKnowledge;
import bizatlas.v2.authority.domain.IdentitySubject;
import bizatlas.v2.authority.domain.ReadingPurpose;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 产品设计浏览从同一个授权快照取得目录和已发行知识，精确卡片详情沿用知识读取接口。 */
@Service
public class ReadDesignReference {
    private static final int PAGE_SIZE = 24;
    private static final int QUERY_LIMIT = 200;
    private static final int KEY_LIMIT = 191;
    private static final Pattern STABLE_KEY = Pattern.compile("[a-z][a-z0-9-]*(\\.[a-z0-9][a-z0-9-]*)+");
    private final VerifyMembership policy;
    private final DesignReferenceStore store;
    private final ObjectMapper json;

    ReadDesignReference(VerifyMembership policy, DesignReferenceStore store, ObjectMapper json) {
        this.policy = policy;
        this.store = store;
        this.json = json;
    }

    /** 缺省只读本用途的当前头，翻页必须继续使用显式发行。 */
    public VerifyMembership.Read<Catalog> browse(IdentitySubject subject, ReadingPurpose purpose, Long sequence, Filter filter) {
        if (sequence == null && filter.after() != null) throw invalid();
        return policy.protect(subject, () -> {
            var snapshot = store.release(purpose.channel(), sequence);
            if (snapshot == null) return null;
            if (filter.kind() == Kind.MENU) return menus(snapshot, purpose, filter.module());

            var window = store.browse(snapshot.manifest(), purpose.formal(), filter, PAGE_SIZE + 1);
            var items = window.stream().limit(PAGE_SIZE)
                    .map(row -> new Card(row.id(), row.version(), row.title(), row.summary())).toList();
            String next = window.size() > PAGE_SIZE ? items.getLast().id() : null;
            var domains = store.domains(snapshot.taxonomy()).stream().map(row -> new Domain(row.code(), row.title())).toList();
            return new Catalog(snapshot.sequence(), purpose.code(), domains, items,
                    store.total(snapshot.manifest(), purpose.formal(), filter), next, List.of(), null, List.of());
        });
    }

    private Catalog menus(DesignReferenceStore.Snapshot snapshot, ReadingPurpose purpose, String module) {
        var rows = store.modules(snapshot.manifest(), purpose.formal(), module);
        Map<String, List<Module>> byTopic = new LinkedHashMap<>();
        var names = new LinkedHashMap<String, String>();
        DesignReferenceStore.ModuleRow selected = null;
        for (var row : rows) {
            byTopic.computeIfAbsent(row.topic(), key -> new ArrayList<>()).add(new Module(row.key(), row.title(), row.topic()));
            names.putIfAbsent(row.topic(), row.topicTitle());
            if (row.key().equals(module)) selected = row;
        }
        var groups = byTopic.entrySet().stream()
                .map(entry -> new ModuleGroup(entry.getKey(), names.get(entry.getKey()), entry.getValue())).toList();
        return new Catalog(snapshot.sequence(), purpose.code(), List.of(), List.of(), 0, null, groups,
                selected == null ? null : new Module(selected.key(), selected.title(), selected.topic()),
                selected == null ? List.of() : moduleMenus(snapshot, purpose, selected));
    }

    /** 菜单模板只披露系统内仍可读的精确成员，角色标签描述模板用途。 */
    private List<Menu> moduleMenus(DesignReferenceStore.Snapshot snapshot, ReadingPurpose purpose, DesignReferenceStore.ModuleRow module) {
        if (module.refs() == null) return List.of();
        var exact = texts(json.readTree(module.refs())).stream().distinct()
                .map(ref -> ExactKnowledge.parseReference(snapshot.sequence(), ref)).toList();
        if (exact.isEmpty()) return List.of();
        var cards = store.references(snapshot.manifest(), purpose.formal(), exact).stream()
                .collect(Collectors.toMap(DesignReferenceStore.Card::exactKey, Function.identity()));
        if (cards.isEmpty()) return List.of();

        var menus = new ArrayList<Menu>();
        for (var row : store.menus(snapshot.manifest(), purpose.formal(), module.key())) {
            var entries = new ArrayList<MenuEntry>();
            if (row.entries() == null) continue;
            for (JsonNode node : json.readTree(row.entries())) {
                var card = cards.get(node.path("ref").asString());
                var path = texts(node.path("path"));
                if (card != null && !path.isEmpty()) {
                    entries.add(new MenuEntry(path, card.title(), new Ref(ExactKnowledge.WORKSPACE, card.id(), card.version())));
                }
            }
            if (!entries.isEmpty()) menus.add(new Menu(row.terminal(), row.role(), entries));
        }
        return List.copyOf(menus);
    }

    private static List<String> texts(JsonNode node) {
        var values = new ArrayList<String>();
        for (JsonNode value : node) {
            if (value.isString()) values.add(value.stringValue());
        }
        return List.copyOf(values);
    }

    private static ValidationException invalid() {
        return new ValidationException(DesignReferenceErrorCode.INVALID_FILTER);
    }

    /** 固定查询输入只接受三种受支持的导航类型。 */
    public enum Kind {
        PAGE("UX_PATTERN"), FUNCTION("FUNCTION"), MENU("MENU");

        private final String code;

        Kind(String code) { this.code = code; }
        public String getCode() { return code; }

        static Kind parse(String raw) {
            if (raw == null) return PAGE;
            for (var kind : values()) {
                if (kind.code.equals(raw)) return kind;
            }
            throw invalid();
        }
    }

    /** 筛选项只影响目录召回，不能放宽发行、版本和当前用户的可见范围。 */
    public record Filter(Kind kind, String q, String domain, String after, String module) {
        public static Filter parse(String kind, String q, String domain, String after, String module) {
            if (q != null && q.length() > QUERY_LIMIT) throw invalid();
            return new Filter(Kind.parse(kind), q == null || q.isBlank() ? null : q.strip(), key(domain), key(after), key(module));
        }

        private static String key(String raw) {
            if (raw == null || raw.isEmpty()) return null;
            if (raw.length() > KEY_LIMIT || !STABLE_KEY.matcher(raw).matches()) throw invalid();
            return raw;
        }
    }

    public record Catalog(long sequence, String purpose, List<Domain> domains, List<Card> items, long total, String nextCursor,
                          List<ModuleGroup> groups, Module selected, List<Menu> menus) {}
    public record Domain(String code, String title) {}
    public record Card(String id, long version, String title, String summary) {}
    public record ModuleGroup(String key, String title, List<Module> modules) {}
    public record Module(String key, String title, String topic) {}
    public record Menu(String terminal, String role, List<MenuEntry> entries) {}
    public record MenuEntry(List<String> path, String title, Ref ref) {}
    public record Ref(String workspace, String id, long version) {}
}
