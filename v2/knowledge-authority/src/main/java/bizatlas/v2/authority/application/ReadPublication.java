package bizatlas.v2.authority.application;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import bizatlas.v2.authority.application.PublicationReadStore.Card;
import bizatlas.v2.authority.application.PublicationReadStore.Topic;
import bizatlas.v2.authority.domain.ExactKnowledge;
import bizatlas.v2.authority.domain.IdentitySubject;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** 将冻结目录和精确发行成员组合成使用端页面，并复用当前权限及撤回的策略修订检查。 */
@Service
public class ReadPublication {
    private static final String ATLAS = "atlas";
    private static final String FLOW = "FLOW";
    private static final String PLANNED = "PLANNED";
    private static final String SEMICOLON = "SEMICOLON";
    private final VerifyMembership policy;
    private final MembershipRepository membership;
    private final PublicationReadStore store;
    private final ObjectMapper json;
    private final JsonNode legacyFlows;

    ReadPublication(VerifyMembership policy, MembershipRepository membership, PublicationReadStore store, ObjectMapper json) throws IOException {
        this.policy = policy;
        this.membership = membership;
        this.store = store;
        this.json = json;
        // 旧发行尚未冻结部分流程图示，兼容 V1 已存在的精确版本规格。
        try (var input = new ClassPathResource("seed/product-design/map-presentations.json").getInputStream()) {
            legacyFlows = json.readTree(input).path("flows");
        }
    }

    /** 默认取已提交探索头指针，指定历史发行时保持原选择。 */
    public VerifyMembership.Read<MapPage> map(IdentitySubject subject, Long sequence, String topic, boolean includeFlowOptions) {
        return policy.protect(subject, () -> {
            Long selected = sequence == null ? membership.headSequence() : sequence;
            return selected == null ? null : loadMap(selected, topic, includeFlowOptions);
        });
    }

    /** 领域百科用同一发行词表定位领域，知识列表只披露仍可读的精确成员。 */
    public VerifyMembership.Read<DomainPage> domain(IdentitySubject subject, long sequence, String code) {
        return policy.protect(subject, () -> {
            var term = store.domain(sequence, code);
            if (term == null) return null;
            var topics = new ArrayList<DomainLink>();
            var gaps = new ArrayList<String>();
            for (var topic : store.domainTopics(sequence, code)) {
                topics.add(new DomainLink(topic.key(), topic.title()));
                if (topic.groups() == null) continue;
                for (var group : json.readTree(topic.groups())) {
                    if (!group.path("ref").isTextual() && PLANNED.equals(group.path("status").asText())) {
                        gaps.add(group.path("title").asText());
                    }
                }
            }
            return new DomainPage(sequence, term.title(), term.definition(), topics, gaps, store.domainCards(sequence, code));
        });
    }

    /** 详情与同页引用共享同一快照，历史链接也要仍可读。 */
    public VerifyMembership.Read<Detail> detail(IdentitySubject subject, ExactKnowledge exact) {
        return policy.protect(subject, () -> {
            var entry = store.entry(exact);
            if (entry == null) return null;
            var body = json.readTree(entry.body());
            var sections = textSections(body);
            var relations = store.relations(exact).stream().map(row -> new Related(row.type(), row.reason(),
                    json.readTree(row.conditions() == null ? "{}" : row.conditions()), row.strength(),
                    row.id(), row.version(), row.title(), row.outgoing())).toList();
            return new Detail(exact, entry.type(), entry.title(), entry.summary(), entry.scope(), sections,
                    FLOW.equals(entry.type()) ? flow(exact, sections, relations) : null, relations,
                    store.versions(exact.knowledgeId()), claims(exact));
        });
    }

    /** 两个精确版本都在当前授权下可读时，才返回原始文本字段差异。 */
    public VerifyMembership.Read<List<Change>> compare(IdentitySubject subject, ExactKnowledge current, ExactKnowledge base) {
        return policy.protect(subject, () -> {
            var after = store.entry(current);
            var before = store.entry(base);
            if (after == null || before == null) return null;
            var previous = comparable(before);
            var next = comparable(after);
            var paths = new LinkedHashSet<>(previous.keySet());
            paths.addAll(next.keySet());
            return paths.stream().filter(path -> !Objects.equals(previous.get(path), next.get(path)))
                    .map(path -> new Change(path, previous.get(path), next.get(path))).toList();
        });
    }

    private Map<String, String> comparable(PublicationReadStore.Entry entry) {
        var result = new LinkedHashMap<String, String>();
        result.put("title", entry.title());
        result.put("summary", entry.summary());
        result.put("scope", entry.scope());
        textSections(json.readTree(entry.body())).forEach((key, value) -> result.put("body/" + key, value));
        return result;
    }

    private List<Claim> claims(ExactKnowledge exact) {
        var claims = new LinkedHashMap<String, Claim>();
        for (var row : store.claimSources(exact)) {
            var claim = claims.computeIfAbsent(row.claimKey(), key -> new Claim(key, row.text(), row.level(), new ArrayList<>()));
            if (row.url() != null) claim.sources().add(new Source(row.title(), row.url(), row.locator()));
        }
        return List.copyOf(claims.values());
    }

    private MapPage loadMap(long sequence, String topic, boolean includeFlowOptions) {
        var index = store.topics(sequence);
        if (index.isEmpty()) return null;
        if (ATLAS.equals(topic)) return new MapPage(sequence, index, null);
        var current = index.stream().filter(item -> item.key().equals(topic)).findFirst().orElse(null);
        if (current == null) return null;
        String stored = store.topic(sequence, topic);
        if (stored == null) return null;
        var selected = json.readTree(stored);
        var visible = new HashMap<String, Card>();
        var references = new LinkedHashSet<String>();
        selected.path("domains").properties().forEach(domain -> treeReferences(domain.getValue().path("groups"), references));
        for (JsonNode group : selected.path("moduleGroups")) {
            for (JsonNode module : group.path("modules")) {
                for (JsonNode ref : module.path("refs")) references.add(ref.asText());
            }
        }
        store.cards(sequence, references.stream().map(ref -> ExactKnowledge.parseReference(sequence, ref)).toList())
                .forEach(card -> visible.put(card.key(), card));
        var domains = selected.path("domains").properties().stream().map(domain -> new Domain(domain.getKey(),
                domain.getValue().path("title").asText(), domain.getValue().path("definition").asText(),
                nodes(domain.getValue().path("groups"), visible, topic + "." + domain.getKey()))).toList();
        var groups = new ArrayList<ModuleGroup>();
        for (JsonNode group : selected.path("moduleGroups")) {
            var modules = new ArrayList<Module>();
            for (JsonNode module : group.path("modules")) {
                var cards = new ArrayList<Card>();
                for (JsonNode ref : module.path("refs")) {
                    Card match = visible.get(ref.asText());
                    if (match != null) cards.add(match);
                }
                if (!cards.isEmpty()) modules.add(new Module(module.path("key").asText(), module.path("title").asText(),
                        module.path("domain").asText(), cards));
            }
            if (!modules.isEmpty()) groups.add(new ModuleGroup(group.path("title").asText(), modules));
        }
        var related = new ArrayList<Topic>();
        for (JsonNode neighbor : selected.path("related")) {
            index.stream().filter(item -> item.key().equals(neighbor.asText())).findFirst().ifPresent(related::add);
        }
        var flows = store.flows(sequence, topic);
        return new MapPage(sequence, index, new TopicPage(current, domains, groups, flows, related,
                includeFlowOptions ? flowOptions(sequence, flows) : Map.of()));
    }

    /** 仅在流程视图查询教学索引，保持能力树和模块导航的原有读取预算。 */
    private Map<String, FlowOption> flowOptions(long sequence, List<Card> flows) {
        if (flows.isEmpty()) return Map.of();
        var options = new LinkedHashMap<String, FlowOption>();
        String storedPresentations = store.flowPresentations(sequence);
        var presentations = storedPresentations == null ? json.createObjectNode() : json.readTree(storedPresentations);
        for (var card : flows) {
            var spec = presentation(presentations.path(card.key()), card.key());
            if (spec.isObject()) {
                options.put(card.key(), new FlowOption(spec.path("kind").asText(),
                        spec.path("primary").asBoolean() || legacyFlows.path(card.key()).path("primary").asBoolean()));
            }
        }
        return options;
    }

    private void treeReferences(JsonNode nodes, Set<String> references) {
        for (JsonNode node : nodes) {
            if (node.path("ref").isTextual()) references.add(node.path("ref").asText());
            treeReferences(node.path("children"), references);
        }
    }

    /** 目录中的撤回引用与下属节点一起隐藏。无引用的节点保留规划语义。 */
    private List<Node> nodes(JsonNode source, Map<String, Card> visible, String prefix) {
        var result = new ArrayList<Node>();
        for (JsonNode node : source) {
            String exact = node.path("ref").asText(null);
            var card = visible.get(exact);
            if (exact != null && card == null) continue;
            String title = card == null ? node.path("title").asText() : card.title();
            String segment = node.path("key").asText(null);
            if (segment == null) segment = card == null ? plannedKey(title) : card.id();
            result.add(new Node(node.path("key").asText(title), title, node.path("level").asText(), node.path("definition").asText(),
                    card, nodes(node.path("children"), visible, prefix), prefix + "." + segment));
        }
        return result;
    }

    /** 早期目录未提供规划节点标识，沿用原深链接的标题摘要。 */
    private static String plannedKey(String title) {
        try {
            return "planned-" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(title.getBytes(StandardCharsets.UTF_8)), 0, 6);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private Map<String, String> textSections(JsonNode body) {
        var fields = new LinkedHashMap<String, String>();
        body.properties().forEach(field -> {
            if (field.getValue().isTextual()) fields.put(field.getKey(), field.getValue().asText());
        });
        return fields;
    }

    /** 提供与正文一致的图示及教学。引用和讲解先经过同发行权威过滤。 */
    private Flow flow(ExactKnowledge exact, Map<String, String> sections, List<Related> relations) {
        String original = sections.getOrDefault("steps", "");
        String exceptions = sections.getOrDefault("branches", "");
        String stored = store.flowPresentation(exact);
        JsonNode teaching = stored == null ? json.createObjectNode() : json.readTree(stored);
        String key = exact.knowledgeId() + "@" + exact.version();
        JsonNode layout = presentation(teaching.path("presentation"), key);
        if (!layout.isObject()) {
            String[] publishedSteps = split(original, "→");
            List<Step> steps = publishedSteps.length < 2 ? List.of() : Arrays.stream(publishedSteps)
                    .map(text -> new Step(text, "", text, List.of(), List.of())).toList();
            return new Flow(original, exceptions, steps, null);
        }
        var spec = (ObjectNode) layout.deepCopy();
        String[] clauses = split(exceptions, "[；;]");
        String[] execution = split(original, SEMICOLON.equals(spec.path("separator").asText()) ? "[；;]" : "→");
        var layoutSteps = spec.path("steps");
        if (!layoutSteps.isArray() || execution.length != layoutSteps.size()
                || !layoutSteps.valueStream().allMatch(JsonNode::isObject)) {
            return new Flow(original, exceptions, List.of(), null);
        }
        if (spec.has("transitions")) {
            var transitions = spec.path("transitions").valueStream().filter(edge -> {
                String evidence = edge.path("evidence").asText();
                return !evidence.isBlank() && (original.contains(evidence) || exceptions.contains(evidence));
            }).toList();
            spec.putArray("transitions").addAll(transitions);
        }
        var relationIndex = new HashMap<String, Related>();
        relations.forEach(peer -> relationIndex.put(peer.id() + "@" + peer.version(), peer));
        var notes = teaching.path("notes");
        var guideCards = guideCards(exact.sequence(), notes);
        var steps = new ArrayList<Step>();
        for (int i = 0; i < execution.length; i++) {
            var step = (ObjectNode) layoutSteps.path(i);
            var branches = new ArrayList<String>();
            var related = new ArrayList<Related>();
            for (JsonNode branch : spec.path("branches")) {
                int clause = branch.path("clause").asInt(-1);
                if (branch.path("step").asInt(-1) == i && clause >= 0 && clause < clauses.length) branches.add(clauses[clause]);
            }
            for (JsonNode ref : step.path("related")) {
                var link = relationIndex.get(ref.asText());
                if (link != null) related.add(link);
            }
            var allowed = step.putArray("related");
            related.forEach(link -> allowed.add(link.id() + "@" + link.version()));
            step.remove("guide");
            var note = notes.path(i);
            if (note.isObject() && step.path("label").asText().equals(note.path("step").asText())) {
                var guide = accessibleGuide((ObjectNode) note, guideCards);
                if (guide != null) step.set("guide", guide);
            }
            steps.add(new Step(step.path("label").asText(execution[i]), step.path("lane").asText(), execution[i], branches, related));
        }
        return new Flow(original, exceptions, steps, spec);
    }

    private JsonNode presentation(JsonNode frozen, String key) {
        return frozen.isObject() ? frozen : legacyFlows.path(key);
    }

    private Map<String, Card> guideCards(long sequence, JsonNode notes) {
        var references = new LinkedHashSet<String>();
        for (var note : notes) {
            for (var link : note.path("links")) {
                if (link.path("ref").isTextual()) references.add(link.path("ref").asText());
            }
        }
        var visible = new HashMap<String, Card>();
        store.cards(sequence, references.stream().map(key -> ExactKnowledge.parseReference(sequence, key)).toList())
                .forEach(card -> visible.put(card.key(), card));
        return visible;
    }

    /** 讲解引用一旦失效，整段回退到当前流程原文，避免从附属叙述推断已撤回的依据。 */
    private ObjectNode accessibleGuide(ObjectNode note, Map<String, Card> visible) {
        var guide = note.deepCopy();
        var links = guide.path("links");
        if (!links.isArray() || links.isEmpty()) return null;
        for (var link : links) {
            var card = visible.get(link.path("ref").asText());
            if (card == null) return null;
            ((ObjectNode) link).put("title", card.title());
        }
        return guide;
    }

    private static String[] split(String text, String separator) {
        return Arrays.stream(text.split(separator)).map(String::strip).filter(value -> !value.isEmpty()).toArray(String[]::new);
    }

    public record MapPage(long sequence, List<Topic> topics, TopicPage selected) {}
    public record DomainPage(long sequence, String title, String definition, List<DomainLink> topics, List<String> gaps, List<Card> cards) {}
    public record DomainLink(String key, String title) {}
    public record TopicPage(Topic topic, List<Domain> domains, List<ModuleGroup> groups, List<Card> flows,
                            List<Topic> related, Map<String, FlowOption> flowOptions) {}
    public record FlowOption(String kind, boolean primary) {}
    public record Domain(String key, String title, String definition, List<Node> nodes) {}
    public record Node(String key, String title, String level, String definition, Card card, List<Node> children, String stableKey) {}
    public record ModuleGroup(String title, List<Module> modules) {}
    public record Module(String key, String title, String domain, List<Card> cards) {}
    public record Detail(ExactKnowledge reference, String type, String title, String summary, String scope, Map<String, String> sections,
                         Flow flow, List<Related> relations, List<PublicationReadStore.Version> versions, List<Claim> claims) {}
    public record Claim(String key, String text, String level, List<Source> sources) {}
    public record Source(String title, String url, String locator) {}
    public record Change(String path, String before, String after) {}
    public record Related(String type, String reason, JsonNode conditions, String strength, String id,
                          long version, String title, boolean outgoing) {}
    public record Flow(String original, String exceptions, List<Step> steps, JsonNode presentation) {}
    public record Step(String label, String lane, String execution, List<String> branches, List<Related> related) {}
}
