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
import bizatlas.v2.authority.domain.ReadingPurpose;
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
    private static final String READABLE_MODULE = "READABLE";
    private static final String UNREADABLE_MODULE = "NO_READABLE_REFERENCE";
    private static final String SOLUTION_PACK_PREFIX = "pkg.solution.";
    private static final String SEMICOLON = "SEMICOLON";
    private final VerifyMembership policy;
    private final MembershipRepository membership;
    private final PublicationReadStore store;
    private final ObjectMapper json;
    private final JsonNode legacyFlows;
    private final JsonNode moduleReviews;
    private final JsonNode legacyOrderDesign;
    private final PublicationBody bodies;
    private final ReadPublishedMedia media;

    ReadPublication(VerifyMembership policy, MembershipRepository membership, PublicationReadStore store, ObjectMapper json,
                    PublicationBody bodies, ReadPublishedMedia media) throws IOException {
        this.policy = policy;
        this.membership = membership;
        this.store = store;
        this.json = json;
        this.bodies = bodies;
        this.media = media;
        // 旧发行尚未冻结部分流程图示，兼容 V1 已存在的精确版本规格。
        try (var input = new ClassPathResource("seed/product-design/map-presentations.json").getInputStream()) {
            var presentations = json.readTree(input);
            legacyFlows = presentations.path("flows");
            moduleReviews = presentations.path("modules");
        }
        try (var input = new ClassPathResource("contract/verification/订单列表结构化示例.json").getInputStream()) {
            legacyOrderDesign = json.readTree(input);
        }
    }

    /** 默认取已提交探索头指针，指定历史发行时保持原选择。修订变化时连同页面一起重读，供搜索核对并行结果。 */
    public VerifyMembership.Read<MapPage> map(IdentitySubject subject, Long sequence, String topic, boolean includeFlowOptions) {
        return policy.protect(subject, epoch -> {
            Long selected = sequence == null ? membership.headSequence() : sequence;
            return selected == null ? null : loadMap(selected, epoch, topic, includeFlowOptions);
        });
    }

    /** 方案必须有冻结包关联、当前可读模块成员及当期已核对的精确锚点。 */
    public VerifyMembership.Read<IndustrySolutions> industrySolutions(IdentitySubject subject, Long sequence) {
        return policy.protect(subject, () -> {
            Long selected = sequence == null ? membership.headSequence() : sequence;
            return selected == null ? null : loadIndustrySolutions(selected);
        });
    }

    private IndustrySolutions loadIndustrySolutions(long sequence) {
        var rows = store.industryModules(sequence, SOLUTION_PACK_PREFIX);
        if (rows.isEmpty() && store.topics(sequence).isEmpty()) return null;
        var moduleRefs = new LinkedHashMap<PublicationReadStore.IndustryModule, List<String>>();
        var references = new LinkedHashSet<String>();
        for (var row : rows) {
            var refs = row.refs() == null ? List.<String>of() : json.readTree(row.refs()).valueStream().map(JsonNode::stringValue).toList();
            moduleRefs.put(row, refs);
            references.addAll(refs);
            addReviewAnchors(references, sequence, row.key());
        }
        var visible = visibleCards(sequence, references);
        var solutions = new ArrayList<IndustrySolution>();
        moduleRefs.forEach((row, refs) -> {
            var cards = refs.stream().map(visible::get).filter(Objects::nonNull).toList();
            String depth = reviewedDepth(sequence, row.key(), visible.keySet());
            if (!cards.isEmpty() && depth != null) {
                solutions.add(new IndustrySolution(row.topic(), row.topicTitle(), row.key(), row.title(),
                        description(row.definition(), cards), depth));
            }
        });
        return new IndustrySolutions(sequence, List.copyOf(solutions));
    }

    private void addReviewAnchors(Set<String> references, long sequence, String module) {
        for (var review : applicableReviews(sequence, module)) {
            review.path("anchors").valueStream().map(JsonNode::stringValue).forEach(references::add);
        }
    }

    private String reviewedDepth(long sequence, String module, Set<String> visible) {
        for (var review : applicableReviews(sequence, module)) {
            if (review.path("anchors").valueStream().map(JsonNode::stringValue).allMatch(visible::contains)) {
                return review.path("depth").stringValue(null);
            }
        }
        return null;
    }

    private List<JsonNode> applicableReviews(long sequence, String module) {
        var result = new ArrayList<JsonNode>();
        for (var review = moduleReviews.path(module); review.isObject(); review = review.path("previous")) {
            if (sequence >= review.path("since").asLong()) result.add(review);
        }
        return result;
    }

    private Map<String, Card> visibleCards(long sequence, Set<String> references) {
        var visible = new HashMap<String, Card>();
        store.cards(sequence, references.stream().map(ref -> ExactKnowledge.parseReference(sequence, ref)).toList())
                .forEach(card -> visible.put(card.key(), card));
        return visible;
    }

    private static String description(String definition, List<Card> cards) {
        if (definition != null || cards.isEmpty()) return definition;
        return cards.stream().filter(card -> "CAPABILITY".equals(card.type())).findFirst()
                .orElse(cards.getFirst()).summary();
    }

    /** 仅在模块依赖面板打开时读取，模块范围只能取自本次探索发行的冻结目录。 */
    public VerifyMembership.Read<List<ModuleDependency>> moduleDependencies(IdentitySubject subject, long sequence, String topic, String module) {
        ExactKnowledge.parseReference(sequence, module + "@1");
        return policy.protect(subject, () -> {
            String catalog = store.topic(sequence, topic);
            if (catalog == null) return null;
            var selected = json.readTree(catalog).path("moduleGroups").valueStream()
                    .flatMap(group -> group.path("modules").valueStream())
                    .filter(item -> module.equals(item.path("key").asText())).findFirst().orElse(null);
            if (selected == null) return null;
            var references = selected.path("refs").valueStream()
                    .map(ref -> ExactKnowledge.parseReference(sequence, ref.asText())).distinct().toList();
            return store.moduleDependencies(sequence, references).stream().map(edge -> new ModuleDependency(
                    new ExactKnowledge(sequence, edge.id(), edge.version()),
                    new ExactKnowledge(sequence, edge.sourceId(), edge.sourceVersion()), edge.sourceTitle(),
                    new ExactKnowledge(sequence, edge.targetId(), edge.targetVersion()), edge.targetTitle(), edge.reason(),
                    edge.strength(), edge.conditions() == null ? null : json.readTree(edge.conditions()))).toList();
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

    /** 缺省链接先解析目标用途的提交头，再选择清单上的精确成员。 */
    public VerifyMembership.Read<ExactKnowledge> current(IdentitySubject subject, String id, Long sequence, ReadingPurpose purpose) {
        return policy.protect(subject, () -> {
            Long selected = sequence == null ? store.head(purpose.channel()) : sequence;
            if (selected == null) return null;
            Long version = store.currentVersion(selected, id, purpose.channel());
            return version == null ? null : new ExactKnowledge(selected, id, version);
        });
    }

    /** 固定用途、精确版本、继承、媒体及历史均采用同一策略快照。 */
    public VerifyMembership.Read<Detail> detail(IdentitySubject subject, ExactKnowledge exact, ReadingPurpose purpose, boolean raw) {
        return policy.protect(subject, () -> {
            String channel = purpose.channel();
            var entry = store.entry(exact, channel);
            if (entry == null) return null;
            var body = bodies.read(exact, entry, channel, raw);
            var relations = store.relations(exact, channel).stream().map(row -> new Related(row.type(), row.reason(),
                    json.readTree(row.conditions() == null ? "{}" : row.conditions()), row.strength(),
                    row.id(), row.version(), row.title(), row.outgoing())).toList();
            String source = store.design(exact, channel);
            var design = source == null ? json.createObjectNode() : json.readTree(source);
            return new Detail(exact, entry.type(), entry.title(), entry.summary(), entry.scope(), body.fields(),
                    FLOW.equals(entry.type()) ? flow(exact, body.fields(), relations, purpose) : null, relations,
                    store.versions(exact.knowledgeId(), channel), claims(exact, channel), purpose.code(), entry.lifecycle(),
                    body.inherited(), body.partial(), designExample(exact, purpose, design.path("structured")),
                    purpose.formal() ? null : researchIllustration(design.path("illustration")), media.readSnapshot(exact, purpose),
                    purpose.formal() ? null : draftClassification(entry));
        });
    }

    /** 修订起草只用探索发行的原始分类，不披露其他分面或把历史条目归入新的专题。 */
    private DraftClassification draftClassification(PublicationReadStore.Entry entry) {
        var stored = json.readTree(entry.classification());
        String topic = stored.path("topic").stringValue(null);
        String domain = stored.path("domain").stringValue(null);
        return topic == null || domain == null ? null : new DraftClassification(topic, domain);
    }

    /** 两个精确版本在指定用途下均可读时，才返回原始文本字段差异。 */
    public VerifyMembership.Read<List<Change>> compare(IdentitySubject subject, ExactKnowledge current, ExactKnowledge base, ReadingPurpose purpose) {
        return policy.protect(subject, () -> {
            var after = store.entry(current, purpose.channel());
            var before = store.entry(base, purpose.channel());
            if (after == null || before == null) return null;
            var previous = comparable(before);
            var next = comparable(after);
            var paths = new LinkedHashSet<>(previous.keySet());
            paths.addAll(next.keySet());
            return paths.stream().filter(path -> !Objects.equals(previous.get(path), next.get(path)))
                    .map(path -> new Change(path, previous.get(path), next.get(path))).toList();
        });
    }

    /** 结构化原型只公开同用途发行内可读的精确链接。历史探索示例没有正式编排资格。 */
    private JsonNode designExample(ExactKnowledge exact, ReadingPurpose purpose, JsonNode input) {
        if (!purpose.formal() && "ux.order.list".equals(exact.knowledgeId()) && exact.version() == 1) input = legacyOrderDesign;
        if (!input.isObject()) return null;
        var edges = Map.of("references", "", "rules", "ref", "metrics", "metricRef", "actions", "functionRef");
        var refs = new LinkedHashSet<String>();
        for (var field : edges.entrySet()) {
            for (var node : input.path(field.getKey())) {
                String value = designReference(node, field.getValue());
                if (value != null) refs.add(value);
            }
        }
        var visible = new LinkedHashSet<String>();
        store.cards(exact.sequence(), refs.stream().map(ref -> ExactKnowledge.parseReference(exact.sequence(), ref)).toList(), purpose.channel())
                .forEach(card -> visible.add(card.key()));
        var output = (ObjectNode) input.deepCopy();
        for (var field : edges.entrySet()) {
            if (!output.path(field.getKey()).isArray()) continue;
            if ("actions".equals(field.getKey())) {
                for (var node : output.path("actions")) {
                    if (node.isObject() && !visible.contains(designReference(node, field.getValue()))) {
                        ((ObjectNode) node).remove(field.getValue());
                    }
                }
            } else {
                var list = output.putArray(field.getKey());
                for (var node : input.path(field.getKey())) {
                    if (visible.contains(designReference(node, field.getValue()))) list.add(node);
                }
            }
        }
        return output;
    }

    private static String designReference(JsonNode node, String field) {
        return (field.isEmpty() ? node : node.path(field)).asText(null);
    }

    private static ResearchIllustration researchIllustration(JsonNode source) {
        if (!"ORIGINAL".equals(source.path("provenance").asText())
                || !"AUTHORIZED_RESEARCH".equals(source.path("reuse").asText())) return null;
        return new ResearchIllustration(source.path("assetId").asText(), source.path("title").asText(), source.path("alt").asText());
    }

    private Map<String, String> comparable(PublicationReadStore.Entry entry) {
        var result = new LinkedHashMap<String, String>();
        result.put("title", entry.title());
        result.put("summary", entry.summary());
        result.put("scope", entry.scope());
        textSections(json.readTree(entry.body())).forEach((key, value) -> result.put("body/" + key, value));
        return result;
    }

    private List<Claim> claims(ExactKnowledge exact, String channel) {
        var claims = new LinkedHashMap<String, Claim>();
        for (var row : store.claimSources(exact, channel)) {
            var claim = claims.computeIfAbsent(row.claimKey(), key -> new Claim(key, row.text(), row.level(), new ArrayList<>()));
            if (row.url() != null) claim.sources().add(new Source(row.title(), row.url(), row.locator()));
        }
        return List.copyOf(claims.values());
    }

    private MapPage loadMap(long sequence, long epoch, String topic, boolean includeFlowOptions) {
        var index = store.topics(sequence);
        if (index.isEmpty()) return null;
        if (ATLAS.equals(topic)) return new MapPage(sequence, epoch, index, null);
        var current = index.stream().filter(item -> item.key().equals(topic)).findFirst().orElse(null);
        if (current == null) return null;
        String stored = store.topic(sequence, topic);
        if (stored == null) return null;
        var selected = json.readTree(stored);
        var references = new LinkedHashSet<String>();
        selected.path("domains").properties().forEach(domain -> treeReferences(domain.getValue().path("groups"), references));
        for (JsonNode group : selected.path("moduleGroups")) {
            for (JsonNode module : group.path("modules")) {
                for (JsonNode ref : module.path("refs")) references.add(ref.asText());
                addReviewAnchors(references, sequence, module.path("key").asText());
            }
        }
        var visible = visibleCards(sequence, references);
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
                String definition = module.path("definition").asText(null);
                String availability = !cards.isEmpty() ? READABLE_MODULE
                        : module.path("refs").isEmpty() ? PLANNED : UNREADABLE_MODULE;
                modules.add(new Module(module.path("key").asText(), module.path("title").asText(),
                        module.path("domain").asText(), cards, description(definition, cards), definition, availability,
                        cards.isEmpty() ? null : reviewedDepth(sequence, module.path("key").asText(), visible.keySet()),
                        module.path("objects").valueStream().map(JsonNode::asText).toList(),
                        module.path("lifecycle").valueStream().map(JsonNode::asText).toList(),
                        module.path("gaps").valueStream().map(JsonNode::asText).toList()));
            }
            if (!modules.isEmpty()) groups.add(new ModuleGroup(group.path("title").asText(), modules));
        }
        var related = new ArrayList<Topic>();
        for (JsonNode neighbor : selected.path("related")) {
            index.stream().filter(item -> item.key().equals(neighbor.asText())).findFirst().ifPresent(related::add);
        }
        var flows = store.flows(sequence, topic);
        return new MapPage(sequence, epoch, index, new TopicPage(current, domains, groups, flows, related,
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
    private Flow flow(ExactKnowledge exact, Map<String, String> sections, List<Related> relations, ReadingPurpose purpose) {
        String original = sections.getOrDefault("steps", "");
        String exceptions = sections.getOrDefault("branches", "");
        String stored = store.flowPresentation(exact, purpose.channel());
        JsonNode teaching = stored == null ? json.createObjectNode() : json.readTree(stored);
        String key = exact.knowledgeId() + "@" + exact.version();
        // 缺少正式编排时只用精确知识正文推导流程步骤，保留旧图示作为探索兼容。
        var frozen = teaching.path("presentation");
        JsonNode layout = purpose.formal() ? frozen : presentation(frozen, key);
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
        var guideCards = guideCards(exact.sequence(), notes, purpose.channel());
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

    private Map<String, Card> guideCards(long sequence, JsonNode notes, String channel) {
        var references = new LinkedHashSet<String>();
        for (var note : notes) {
            for (var link : note.path("links")) {
                if (link.path("ref").isTextual()) references.add(link.path("ref").asText());
            }
        }
        var visible = new HashMap<String, Card>();
        store.cards(sequence, references.stream().map(key -> ExactKnowledge.parseReference(sequence, key)).toList(), channel)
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

    /** policyEpoch 为本页披露通过末尾复核的权威策略修订，与同发行搜索响应按相同口径比较。 */
    public record MapPage(long sequence, long policyEpoch, List<Topic> topics, TopicPage selected) {}
    public record IndustrySolutions(long sequence, List<IndustrySolution> items) {}
    public record IndustrySolution(String topic, String topicTitle, String key, String title, String description, String depth) {}
    public record DomainPage(long sequence, String title, String definition, List<DomainLink> topics, List<String> gaps, List<Card> cards) {}
    public record DomainLink(String key, String title) {}
    public record TopicPage(Topic topic, List<Domain> domains, List<ModuleGroup> groups, List<Card> flows,
                            List<Topic> related, Map<String, FlowOption> flowOptions) {}
    public record FlowOption(String kind, boolean primary) {}
    public record Domain(String key, String title, String definition, List<Node> nodes) {}
    public record Node(String key, String title, String level, String definition, Card card, List<Node> children, String stableKey) {}
    public record ModuleGroup(String title, List<Module> modules) {}
    public record Module(String key, String title, String domain, List<Card> cards, String description, String definition,
                         String availability, String depth, List<String> objects, List<String> lifecycle, List<String> gaps) {}
    public record ModuleDependency(ExactKnowledge reference, ExactKnowledge source, String sourceTitle,
                                   ExactKnowledge target, String targetTitle, String reason,
                                   String strength, JsonNode conditions) {}
    public record Detail(ExactKnowledge reference, String type, String title, String summary, String scope, Map<String, String> sections,
                         Flow flow, List<Related> relations, List<PublicationReadStore.Version> versions, List<Claim> claims,
                         String purpose, String lifecycle, Map<String, ExactKnowledge> inherited, boolean partial,
                         JsonNode designExample, ResearchIllustration researchIllustration, ReadPublishedMedia.Media authoredContent,
                         DraftClassification draftClassification) {}
    public record DraftClassification(String topic, String domain) {}
    public record ResearchIllustration(String assetId, String title, String alt) {}
    public record Claim(String key, String text, String level, List<Source> sources) {}
    public record Source(String title, String url, String locator) {}
    public record Change(String path, String before, String after) {}
    public record Related(String type, String reason, JsonNode conditions, String strength, String id,
                          long version, String title, boolean outgoing) {}
    public record Flow(String original, String exceptions, List<Step> steps, JsonNode presentation) {}
    public record Step(String label, String lane, String execution, List<String> branches, List<Related> related) {}
}
