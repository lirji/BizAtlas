package bizatlas.v2.authority.application;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

import bizatlas.contract.error.SystemException;
import bizatlas.v2.authority.domain.ExactKnowledge;
import bizatlas.v2.authority.domain.IdentitySubject;
import bizatlas.v2.authority.domain.McpCatalogErrorCode;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** STDIO 分页只使用当前有权访问的发行目录和精确关系，Authority 持有披露规则。 */
@Service
public class ReadMcpCatalog {
    private static final int MEMBER_BATCH = 256;
    private static final int MAX_CATALOG_REFERENCES = 10_000;
    private static final List<String> BASE_TOPICS = List.of("ecommerce", "marketing", "discovery", "b-end", "c-end",
            "membership", "commercialization", "open-platform");
    private static final Set<String> SHARED_PAGE_MODULES = Set.of("module.b-end.list", "module.b-end.form", "module.b-end.detail");
    private static final Map<String, String> PAGE_EXCEPTIONS = Map.of(
            "MENU", "此模块提供跨业务页面模式。菜单和终端入口由采用它的具体系统维护。",
            "METRIC", "此模块提供页面模式。运营指标由使用该页面的具体业务定义。");
    private final VerifyMembership policy;
    private final MembershipRepository membership;
    private final PublicationReadStore publications;
    private final McpCatalogStore store;
    private final ObjectMapper json;

    ReadMcpCatalog(VerifyMembership policy, MembershipRepository membership, PublicationReadStore publications,
                   McpCatalogStore store, ObjectMapper json) {
        this.policy = policy;
        this.membership = membership;
        this.publications = publications;
        this.store = store;
        this.json = json;
    }

    /** 分类与专题关联取自已冻结的发行目录，计数只纳入尚可读的精确成员。 */
    public VerifyMembership.Read<List<Domain>> domains(IdentitySubject subject, long sequence) {
        return policy.protect(subject, () -> {
            var topics = topics(sequence);
            if (topics == null) return null;
            var keys = orderedTopics(topics);
            return store.domains(sequence).stream().map(domain -> new Domain(domain.code(), domain.title(),
                    domain.definition(), domain.taxonomyVersion(), keys.stream()
                    .filter(key -> topics.path(key).path("domains").has(domain.code())).toList(),
                    status(domain.count()), domain.count())).toList();
        });
    }

    /** MCP 的全景包括各专题的系统键，分批读取目录中唯一的精确成员以限制 SQL 参数量。 */
    public VerifyMembership.Read<Atlas> atlas(IdentitySubject subject, long sequence) {
        return policy.protect(subject, () -> {
            var topics = topics(sequence);
            if (topics == null) return null;
            var keys = orderedTopics(topics);
            var refs = new LinkedHashSet<String>();
            for (String key : keys) {
                for (var module : modules(topics.path(key))) {
                    module.path("refs").valueStream().map(JsonNode::asText).forEach(refs::add);
                }
            }
            if (refs.size() > MAX_CATALOG_REFERENCES) throw new SystemException(McpCatalogErrorCode.LIMIT_EXCEEDED);
            var visible = visible(sequence, List.copyOf(refs));
            var counts = new HashMap<String, Long>();
            store.topicCounts(sequence).forEach(count -> counts.put(count.code(), count.count()));
            var nodes = new ArrayList<Topic>();
            var groups = new ArrayList<ModuleGroup>();
            for (String key : keys) {
                var topic = topics.path(key);
                String title = field(topic, "title");
                nodes.add(new Topic(key, title, field(topic, "scope"), status(counts.getOrDefault(key, 0L)), field(topic, "gap")));
                var systems = modules(topic).stream().map(module -> module(key, module, visible)).toList();
                if (!systems.isEmpty()) groups.add(new ModuleGroup(title, systems));
            }
            return new Atlas(List.copyOf(nodes), List.copyOf(groups));
        });
    }

    /** 必须先验证查询锚点，精确关系的两端及状态随后在同一权威快照复查。 */
    public VerifyMembership.Read<List<Edge>> relations(IdentitySubject subject, ExactKnowledge exact) {
        return policy.protect(subject, () -> {
            if (!membership.isMember(exact)) return null;
            var rows = store.edges(exact);
            var known = rows.stream().anyMatch(edge -> edge.conditions() != null) ? profile(exact) : Map.<String, List<String>>of();
            return rows.stream().map(edge -> edge(edge, known)).toList();
        });
    }

    /** 章节依赖的每个精确引用均须可读，否则整章不披露。 */
    public VerifyMembership.Read<ModuleNotes> moduleNotes(IdentitySubject subject, long sequence, String topic, String key) {
        return policy.protect(subject, () -> {
            String selectedTopic = publications.topic(sequence, topic);
            if (selectedTopic == null || modules(json.readTree(selectedTopic)).stream()
                    .noneMatch(module -> key.equals(field(module, "key")))) {
                return null;
            }
            String payload = store.guides(sequence, key);
            var guides = payload == null ? json.createArrayNode() : json.readTree(payload);
            var refs = guides.valueStream().flatMap(guide -> guide.path("chapters").valueStream())
                    .flatMap(chapter -> chapter.path("links").valueStream())
                    .map(link -> field(link, "ref")).filter(Objects::nonNull).distinct().toList();
            if (refs.size() > MAX_CATALOG_REFERENCES) throw new SystemException(McpCatalogErrorCode.LIMIT_EXCEEDED);
            var readable = visible(sequence, refs);
            var result = new ArrayList<Guide>();
            for (var guide : guides) {
                var chapters = guide.path("chapters").valueStream().map(chapter -> chapter(chapter, readable))
                        .filter(Objects::nonNull).toList();
                if (!chapters.isEmpty()) result.add(new Guide(field(guide, "key"), field(guide, "title"), chapters));
            }
            return new ModuleNotes(sequence, key, SHARED_PAGE_MODULES.contains(key) ? PAGE_EXCEPTIONS : Map.of(),
                    List.copyOf(result));
        });
    }

    private static Chapter chapter(JsonNode chapter, Map<String, PublicationReadStore.Card> readable) {
        var links = chapter.path("links");
        if (!links.isArray() || links.isEmpty()) return null;
        List<GuideLink> references = new ArrayList<>(links.size());
        for (var link : links) {
            String ref = field(link, "ref");
            var card = readable.get(ref);
            if (card == null) return null;
            references.add(new GuideLink(ref, card.title(), field(link, "purpose")));
        }
        return new Chapter(field(chapter, "key"), field(chapter, "title"), field(chapter, "audience"),
                chapter.path("paragraphs").valueStream().map(JsonNode::asString).toList(),
                field(chapter, "example"), List.copyOf(references));
    }

    private Map<String, List<String>> profile(ExactKnowledge exact) {
        var values = new HashMap<String, List<String>>();
        var facets = store.facets(exact);
        for (var facet : facets) {
            if (facet.dimension() != null && facet.code() != null) {
                values.computeIfAbsent(facet.dimension(), key -> new ArrayList<>()).add(facet.code());
            }
        }
        if (!facets.isEmpty() && facets.getFirst().primaryDomain() != null) {
            values.put("domain", List.of(facets.getFirst().primaryDomain()));
        }
        return values;
    }

    private Edge edge(McpCatalogStore.Edge edge, Map<String, List<String>> profile) {
        var conditions = edge.conditions() == null ? null : json.readTree(edge.conditions());
        var applicable = conditions == null ? SystemPacks.Applicability.MATCH : conditions.isObject()
                ? SystemPacks.applicability(conditions, profile) : SystemPacks.Applicability.UNKNOWN;
        return new Edge(new Ref(edge.id(), edge.version()), new Ref(edge.sourceId(), edge.sourceVersion()),
                new Ref(edge.targetId(), edge.targetVersion()), edge.sourceTitle(), edge.targetTitle(), edge.type(),
                edge.reason(), edge.strength(), applicable.code(), conditions, edge.declaredLevel());
    }

    private JsonNode topics(long sequence) {
        if (!membership.hasRelease(sequence)) return null;
        String payload = publications.catalog(sequence);
        return payload == null ? json.createObjectNode() : json.readTree(payload).path("topics");
    }

    private static List<String> orderedTopics(JsonNode topics) {
        var keys = new ArrayList<>(BASE_TOPICS.stream().filter(topics::has).toList());
        topics.propertyStream().map(Map.Entry::getKey).filter(key -> !BASE_TOPICS.contains(key)).sorted().forEach(keys::add);
        return keys;
    }

    private static List<JsonNode> modules(JsonNode topic) {
        return topic.path("moduleGroups").valueStream().flatMap(group -> group.path("modules").valueStream()).toList();
    }

    private Map<String, PublicationReadStore.Card> visible(long sequence, List<String> refs) {
        var visible = new HashMap<String, PublicationReadStore.Card>();
        for (int offset = 0; offset < refs.size(); offset += MEMBER_BATCH) {
            var batch = refs.subList(offset, Math.min(refs.size(), offset + MEMBER_BATCH)).stream()
                    .map(ref -> ExactKnowledge.parseReference(sequence, ref)).toList();
            publications.cards(sequence, batch).forEach(card -> visible.put(card.key(), card));
        }
        return visible;
    }

    private static Module module(String topic, JsonNode module, Map<String, PublicationReadStore.Card> visible) {
        var refs = module.path("refs");
        var cards = refs.valueStream().map(ref -> visible.get(ref.asText())).filter(java.util.Objects::nonNull).toList();
        var counts = new TreeMap<String, Long>();
        cards.forEach(card -> counts.merge(card.type(), 1L, Long::sum));
        String definition = field(module, "definition");
        if (definition == null && !cards.isEmpty()) {
            definition = cards.stream().filter(card -> "CAPABILITY".equals(card.type())).findFirst()
                    .orElseGet(cards::getFirst).summary();
        }
        String availability = !cards.isEmpty() ? "READABLE" : refs.isEmpty() ? "PLANNED" : "NO_READABLE_REFERENCE";
        return new Module(field(module, "key"), field(module, "title"), field(module, "domain"), topic,
                status(cards.size()), cards.size(), definition, counts, availability);
    }

    private static String status(long count) {
        return count == 0 ? "PLANNED" : "CANDIDATE";
    }

    private static String field(JsonNode node, String key) {
        return node.path(key).asString(null);
    }

    public record Domain(String code, String title, String definition, String taxonomyVersion, List<String> topicKeys,
                         String status, long count) {}
    public record Atlas(List<Topic> topics, List<ModuleGroup> moduleGroups) {}
    public record Topic(String key, String title, String definition, String status, String gap) {}
    public record ModuleGroup(String title, List<Module> modules) {}
    public record Module(String key, String title, String domain, String topic, String status, int count,
                         String description, Map<String, Long> counts, String availability) {}
    public record ModuleNotes(long sequence, String key, Map<String, String> inapplicable, List<Guide> guides) {}
    public record Guide(String key, String title, List<Chapter> chapters) {}
    public record Chapter(String key, String title, String audience, List<String> paragraphs, String example,
                          List<GuideLink> links) {}
    public record GuideLink(String ref, String title, String purpose) {}
    public record Ref(String workspace, String id, long version) {
        Ref(String id, long version) {
            this(ExactKnowledge.WORKSPACE, id, version);
        }
    }
    public record Edge(Ref ref, Ref source, Ref target, String sourceTitle, String targetTitle, String type,
                       String reason, String strength, String applicability, JsonNode conditions, String declaredLevel) {}
}
