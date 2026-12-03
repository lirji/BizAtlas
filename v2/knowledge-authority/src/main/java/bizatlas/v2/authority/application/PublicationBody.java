package bizatlas.v2.authority.application;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import bizatlas.v2.authority.domain.ExactKnowledge;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 按调用者持有的权威策略及用途快照解析正文。页面使用按需读取，知识包用批量读取的同一数据。 */
@Component
class PublicationBody {
    private static final String ANY = "ANY";
    static final String BODY_POINTER = "/body/";
    private static final int MAX_DEPTH = 8;
    private final PublicationReadStore store;
    private final ObjectMapper json;

    PublicationBody(PublicationReadStore store, ObjectMapper json) {
        this.store = store;
        this.json = json;
    }

    /** 页面只投影文本。继承保留每个字段的精确原版本，原样读取只使用当前卡片。 */
    Body read(ExactKnowledge exact, PublicationReadStore.Entry entry, String channel, boolean raw) {
        var result = raw ? own(exact, json.readTree(entry.body()))
                : new Resolver(reference -> snapshot(reference, reference.equals(exact) ? entry : store.entry(reference, channel), channel))
                        .read(exact);
        var fields = new LinkedHashMap<String, String>();
        var inherited = new LinkedHashMap<String, ExactKnowledge>();
        result.fields().forEach((key, field) -> {
            if (field.value().isTextual()) {
                fields.put(key, field.value().asText());
                if (field.kind() == FieldKind.INHERITED) inherited.put(key, field.origin());
            }
        });
        return new Body(fields, inherited, result.partial());
    }

    private Snapshot snapshot(ExactKnowledge exact, PublicationReadStore.Entry entry, String channel) {
        if (entry == null) return null;
        var variants = store.variations(exact, channel).stream().map(edge -> {
            var target = edge.id() == null || edge.version() == null ? null : new ExactKnowledge(exact.sequence(), edge.id(), edge.version());
            return new Variant(target, condition(edge.conditions(), entry.classification()), pointers(edge.inherit()), List.of());
        }).toList();
        return new Snapshot(json.readTree(entry.body()), variants);
    }

    private List<String> pointers(String raw) {
        return raw == null ? List.of() : json.readTree(raw).valueStream().map(JsonNode::asText).toList();
    }

    private Match condition(String input, String classification) {
        if (input == null) return Match.MATCH;
        var known = json.readTree(classification);
        boolean unknown = false;
        for (var condition : json.readTree(input).properties()) {
            var expected = condition.getValue();
            if (expected.isTextual() && ANY.equals(expected.asText())) continue;
            var value = known.path(condition.getKey());
            if (value.isMissingNode()) value = known.path("facets").path(condition.getKey());
            if (value.isMissingNode() && "domain".equals(condition.getKey())) value = known.path("primaryDomain");
            if (value.isMissingNode() || value.isNull() || value.isArray() && value.isEmpty()) unknown = true;
            else if (!overlap(expected, value)) return Match.NO_MATCH;
        }
        return unknown ? Match.UNKNOWN : Match.MATCH;
    }

    private static boolean overlap(JsonNode expected, JsonNode known) {
        if (!expected.isArray()) return expected.equals(known);
        return expected.valueStream().anyMatch(value -> known.isArray()
                ? known.valueStream().anyMatch(value::equals) : value.equals(known));
    }

    private static Resolution own(ExactKnowledge reference, JsonNode fields) {
        var own = new LinkedHashMap<String, Field>();
        fields.properties().forEach(entry -> own.put(entry.getKey(), new Field(entry.getValue(), reference, null, FieldKind.OWN)));
        return new Resolution(own, false, 1);
    }

    private static String fieldKey(String path) {
        if (!path.startsWith(BODY_POINTER)) return "";
        String key = path.substring(BODY_POINTER.length());
        return key.contains("/") ? "" : key.replace("~1", "/").replace("~0", "~");
    }

    /** 每次使用只接受已经被本次用途与权限快照允许的精确基线。跨成员只缓存完全解析的无环结果。 */
    static final class Resolver {
        private final Function<ExactKnowledge, Snapshot> source;
        private final Map<ExactKnowledge, Resolution> completed = new HashMap<>();

        Resolver(Function<ExactKnowledge, Snapshot> source) {
            this.source = source;
        }

        Resolution read(ExactKnowledge reference) {
            return read(reference, new HashSet<>());
        }

        private Resolution read(ExactKnowledge reference, Set<ExactKnowledge> active) {
            if (active.size() >= MAX_DEPTH || active.contains(reference)) return new Resolution(Map.of(), true, 1);
            var previous = completed.get(reference);
            if (previous != null && active.size() + previous.depth() <= MAX_DEPTH) return previous;
            var snapshot = source.apply(reference);
            if (snapshot == null) return new Resolution(Map.of(), true, 1);
            var fields = own(reference, snapshot.fields()).fields();
            boolean partial = false;
            int depth = 1;
            active.add(reference);
            for (var variant : snapshot.variants()) {
                if (variant.match() == Match.NO_MATCH) continue;
                if (variant.match() == Match.UNKNOWN || variant.base() == null) {
                    partial = true;
                    continue;
                }
                var baseline = read(variant.base(), active);
                partial |= baseline.partial();
                depth = Math.max(depth, baseline.depth() + 1);
                for (var pointer : variant.inherit()) {
                    String key = fieldKey(pointer);
                    var field = baseline.fields().get(key);
                    if (field == null) partial = true;
                    else fields.putIfAbsent(key, new Field(field.value(), field.origin(), variant.base(), FieldKind.INHERITED));
                }
                for (var pointer : variant.overrides()) {
                    String key = fieldKey(pointer);
                    var field = fields.get(key);
                    if (field != null) fields.put(key, new Field(field.value(), reference, variant.base(), FieldKind.OVERRIDDEN));
                }
            }
            active.remove(reference);
            var resolved = new Resolution(Collections.unmodifiableMap(fields), partial, depth);
            if (!partial) completed.put(reference, resolved);
            return resolved;
        }
    }

    enum Match { MATCH, NO_MATCH, UNKNOWN }
    enum FieldKind {
        OWN("OWN"), INHERITED("INHERITED"), OVERRIDDEN("OVERRIDDEN");
        private final String code;
        FieldKind(String code) { this.code = code; }
        String code() { return code; }
    }
    record Snapshot(JsonNode fields, List<Variant> variants) {}
    record Variant(ExactKnowledge base, Match match, List<String> inherit, List<String> overrides) {}
    record Field(JsonNode value, ExactKnowledge origin, ExactKnowledge base, FieldKind kind) {}
    record Resolution(Map<String, Field> fields, boolean partial, int depth) {}
    record Body(Map<String, String> fields, Map<String, ExactKnowledge> inherited, boolean partial) {}
}
