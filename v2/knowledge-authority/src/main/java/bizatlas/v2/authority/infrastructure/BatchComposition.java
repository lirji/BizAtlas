package bizatlas.v2.authority.infrastructure;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import bizatlas.contract.error.BusinessException;
import bizatlas.contract.error.SystemException;
import bizatlas.contract.error.ValidationException;
import bizatlas.v2.authority.application.GovernanceRepository.Administrator;
import bizatlas.v2.authority.domain.ExactKnowledge;
import bizatlas.v2.authority.domain.PublicationErrorCode;
import bizatlas.v2.authority.infrastructure.BatchCompositionMapper.Collection;
import bizatlas.v2.authority.infrastructure.BatchCompositionMapper.Member;
import bizatlas.v2.authority.infrastructure.BatchCompositionMapper.Reference;
import bizatlas.v2.authority.infrastructure.BatchCompositionMapper.Relation;
import bizatlas.v2.authority.infrastructure.ReviewReleaseMapper.GeneratedId;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** 在权威发布事务中封存探索关系和设计集合。调用方负责人员授权、策略锁、卡片选集和发行指针。 */
@Repository
class BatchComposition {
    private static final String CATALOG = "catalog.atlas";
    private static final String DESIGN = "design.reference";
    private static final String RELATION = "RELATION";
    private static final String PACKAGE = "PACKAGE";
    private static final String RESEARCH = "RESEARCH";
    private static final String ALLOWED = "EXPLORATION_ALLOWED";
    private static final int MAX_PACKAGE_HOPS = 8;
    private static final Set<String> TYPES = Set.of("CONTAINS", "HAS_SCENARIO", "REALIZED_BY", "GOVERNS",
            "REQUIRES", "RELATED_TO", "CONFLICTS_WITH", "ALTERNATIVE_TO", "VARIANT_OF", "SUPERSEDED_BY", "REFERENCES");
    private static final Set<String> STANCES = Set.of("SUPPORTS", "CONTRADICTS", "CONTEXT");
    private static final Set<String> STRENGTHS = Set.of("HARD", "SOFT");
    private static final Set<String> RESEARCH_LEVELS = Set.of("E0", "E1");
    private static final Set<String> ROLES = Set.of("REQUIRED", "OPTIONAL");
    private final BatchCompositionMapper mapper;
    private final FormalCompositionMapper governance;
    private final ObjectMapper json;

    BatchComposition(BatchCompositionMapper mapper, FormalCompositionMapper governance, ObjectMapper json) {
        this.mapper = mapper;
        this.governance = governance;
        this.json = json;
    }

    /**
     * 将同一事务中已经选定的卡片固定为关系和包的可引用集合。
     * 精确引用缺失、较旧版本竞争或语义断言冲突时由调用方事务整体回滚。
     */
    @Transactional(propagation = Propagation.MANDATORY)
    Counts install(Administrator actor, long taxonomyId, long baseManifestId, long manifestId,
                   JsonNode reviewedPayload, String reason) {
        long workspace = actor.workspaceId();
        var scope = mapper.scope(workspace, baseManifestId, manifestId, taxonomyId, ExactKnowledge.CHANNEL);
        if (scope == null || sequence(reviewedPayload, "baseRelease") != scope.baseSequence()
                || sequence(reviewedPayload, "candidateRelease") != scope.sequence()) {
            throw conflict();
        }
        var catalog = reviewedPayload.path("catalog");
        var design = reviewedPayload.path("design");
        if (!scope.taxonomyVersion().equals(text(catalog, "version")) || !catalog.path("topics").isObject()
                || !design.isObject()) {
            throw invalid();
        }
        var cards = identifiers(mapper.cards(workspace, manifestId));
        var changes = relationChanges(array(reviewedPayload, "relations"), scope.sequence(), cards);
        int baseRelations = mapper.countRelations(baseManifestId);
        int retained = mapper.copyRelations(workspace, baseManifestId, manifestId, changes.keySet());
        for (var relation : changes.values()) {
            storeRelation(actor, manifestId, relation, reason);
        }

        mapper.copyCollections(workspace, baseManifestId, manifestId, Set.of(CATALOG, DESIGN));
        addCollection(workspace, taxonomyId, manifestId,
                new Collection(CATALOG, scope.sequence(), "CATALOG", "参考空间业务目录", catalog.toString()));
        var packs = identifiers(mapper.packages(workspace, manifestId));
        inheritSeedPackages(workspace, manifestId, scope.seedBase(), packs);
        var packageChanges = packageChanges(array(reviewedPayload, "packages"), scope);
        storePackages(workspace, taxonomyId, manifestId, scope.sequence(), packageChanges, cards, packs);
        var media = reviewedPayload.path("media");
        BatchDesignReferences.validate(catalog, design, media, cards.keySet(), packs.keySet());
        addCollection(workspace, taxonomyId, manifestId,
                new Collection(DESIGN, scope.sequence(), "SET", "探索发行设计参考", bindMedia(design, media).toString()));
        return new Counts(changes.size(), packageChanges.size(), retained, baseRelations - retained);
    }

    /** 将冻结媒体的对象摘要和精确素材授权写在同一份设计清单，供 Resource 下载时复验。 */
    private static JsonNode bindMedia(JsonNode design, JsonNode media) {
        var bound = design.deepCopy();
        for (var entry : media) {
            String ref = entry.path("knowledgeId").asText() + "@" + entry.path("version").asLong();
            var illustration = (ObjectNode) bound.path("reading").path(ref).path("example").path("illustration");
            illustration.put("sha256", entry.path("sha256").asText());
        }
        return bound;
    }

    private Map<String, RelationChange> relationChanges(JsonNode list, long sequence, Map<String, Long> cards) {
        var changes = new LinkedHashMap<String, RelationChange>();
        for (var input : list) {
            var reference = exact(sequence, input, "rel.");
            String source = text(input, "source");
            String target = text(input, "target");
            String type = text(input, "type");
            String level = text(input, "evidenceLevel");
            String state = text(input, "state");
            JsonNode primary = input.path("primary");
            String strength = optionalText(input, "strength");
            LocalDate from = date(input, "effectiveFrom");
            LocalDate until = date(input, "effectiveUntil");
            if (source.equals(target) || !TYPES.contains(type) || !RESEARCH_LEVELS.contains(level)
                    || !"DRAFT".equals(state) || !validPrimary(type, primary)
                    || source.length() > 191 || target.length() > 191
                    || ("REQUIRES".equals(type) ? !STRENGTHS.contains(strength == null ? "" : strength) : strength != null)
                    || (from != null && until != null && !from.isBefore(until))) {
                throw invalid();
            }
            var evidence = input.path("evidence");
            if ((!evidence.isMissingNode() && !evidence.isArray()) || ("E1".equals(level)
                    && evidence.valueStream().noneMatch(link -> "SUPPORTS".equals(link.path("stance").asString(""))))) {
                throw invalid();
            }
            // 摘要沿用已有精确端点及条件序列化，保留数据库清单内语义唯一约束。
            byte[] sha = digest(json.writeValueAsBytes(List.of(source, target, type, input.path("conditions"))));
            var row = new Relation(reference.knowledgeId(), reference.version(), require(cards, source), require(cards, target),
                    source, target, type, state, level, text(input, "reason"), wire(input, "conditions"),
                    primary.isBoolean() ? primary.asBoolean() : null, strength, wire(input, "inherit"), wire(input, "override"),
                    from, until, sha);
            if (changes.putIfAbsent(reference.knowledgeId(), new RelationChange(row, evidence)) != null) throw invalid();
        }
        return changes;
    }

    private static boolean validPrimary(String type, JsonNode primary) {
        return "HAS_SCENARIO".equals(type) ? primary.isBoolean() : primary.isMissingNode();
    }

    private void storeRelation(Administrator actor, long manifest, RelationChange change, String reason) {
        long workspace = actor.workspaceId();
        var relation = change.row();
        requireNew(mapper.latestRelation(workspace, relation.stable()), relation.version());
        var generated = new GeneratedId();
        requireOne(mapper.addRelation(workspace, relation, generated));
        long relationId = generated.getId();
        int position = 0;
        for (var item : change.evidence()) {
            Long source = mapper.allowedSource(workspace, text(item, "source"));
            String stance = text(item, "stance");
            if (source == null || !STANCES.contains(stance)) throw invalid();
            requireOne(mapper.addEvidence(relationId, source, position++, text(item, "locator"), stance));
        }
        requireOne(governance.record(actor, RELATION, relationId, ALLOWED, reason));
        requireOne(mapper.includeRelation(manifest, relationId, relation.sha()));
    }

    private Map<String, PackageChange> packageChanges(JsonNode list, BatchCompositionMapper.Scope scope) {
        var changes = new LinkedHashMap<String, PackageChange>();
        var stableIds = new HashSet<String>();
        for (var value : list) {
            var exact = exact(scope.sequence(), value, "pkg.");
            if (!stableIds.add(exact.knowledgeId()) || !RESEARCH.equals(text(value, "use"))
                    || !scope.taxonomyVersion().equals(text(value, "taxonomyVersion"))) {
                throw invalid();
            }
            changes.put(ref(exact), new PackageChange(exact, value));
        }
        var visited = new HashSet<String>();
        changes.keySet().forEach(key -> validateDependencies(key, changes, new HashSet<>(), visited));
        return changes;
    }

    private void validateDependencies(String key, Map<String, PackageChange> changes, Set<String> active, Set<String> visited) {
        if (!changes.containsKey(key) || visited.contains(key)) return;
        if (active.size() >= MAX_PACKAGE_HOPS || !active.add(key)) throw invalid();
        for (var dep : array(changes.get(key).payload(), "dependsOn")) {
            validateDependencies(text(dep), changes, active, visited);
        }
        active.remove(key);
        visited.add(key);
    }

    private void storePackages(long workspace, long taxonomy, long manifest, long sequence, Map<String, PackageChange> changes,
                               Map<String, Long> cards, Map<String, Long> packs) {
        if (changes.isEmpty()) return;
        var relations = identifiers(mapper.relations(workspace, manifest));
        for (var change : changes.values()) {
            var ref = change.reference();
            requireNew(mapper.latestPackage(workspace, ref.knowledgeId()), ref.version());
            long id = addCollection(workspace, taxonomy, manifest,
                    new Collection(ref.knowledgeId(), ref.version(), PACKAGE, text(change.payload(), "title"), change.payload().toString()));
            packs.put(ref(ref), id);
        }
        for (var change : changes.entrySet()) {
            storeEntries(require(packs, change.getKey()), sequence, change.getValue().payload(), cards, relations, packs);
        }
    }

    private void storeEntries(long collection, long sequence, JsonNode pack, Map<String, Long> cards,
                              Map<String, Long> relations, Map<String, Long> packs) {
        int position = 0;
        var seen = new HashSet<String>();
        var members = array(pack, "members");
        if (members.isEmpty()) throw invalid();
        for (var member : members) {
            String reference = text(member, "ref");
            String role = text(member, "role");
            if (!seen.add(reference) || !ROLES.contains(role)) throw invalid();
            addEntry(collection, position++, "CARD", reference, require(cards, reference), null, null, role, text(member, "reason"));
        }
        for (var relation : array(pack, "relations")) {
            String reference = text(relation);
            if (!seen.add(reference)) throw invalid();
            addEntry(collection, position++, RELATION, reference, null, require(relations, reference), null, null, null);
        }
        for (var dependency : array(pack, "dependsOn")) {
            String reference = text(dependency);
            parse(sequence, reference);
            if (!seen.add(reference)) throw invalid();
            addEntry(collection, position++, "DEPENDENCY", reference, null, null, require(packs, reference), null, null);
        }
    }

    private void addEntry(long collection, int position, String kind, String label, Long card, Long relation, Long dependency,
                          String role, String note) {
        requireOne(mapper.addEntry(collection, new Member(position, "member-" + position, kind, label,
                card, relation, dependency, role, note)));
    }

    private long addCollection(long workspace, long taxonomy, long manifest, Collection collection) {
        var generated = new GeneratedId();
        requireOne(mapper.addCollection(workspace, taxonomy, collection, generated));
        requireOne(mapper.includeCollection(manifest, generated.getId()));
        return generated.getId();
    }

    /** 成为原生清单一部分之前，历史种子只通过已冻结计划绑定其精确包版本。 */
    private void inheritSeedPackages(long workspace, long manifest, Long seedBase, Map<String, Long> current) {
        if (seedBase == null) return;
        var legacy = legacyReferences(seedBase);
        if (legacy.isEmpty()) return;
        for (var pack : mapper.legacyPackages(workspace, legacy)) {
            if (current.putIfAbsent(pack.exact(), pack.id()) == null) requireOne(mapper.includeCollection(manifest, pack.id()));
        }
        if (legacy.stream().map(BatchComposition::ref).anyMatch(reference -> !current.containsKey(reference))) {
            throw conflict();
        }
    }

    private List<ExactKnowledge> legacyReferences(long seedBase) {
        var plan = frozen("releases.json").valueStream().filter(record -> record.path("sequence").asLong() == seedBase)
                .findFirst().orElseThrow(BatchComposition::conflict);
        var exact = new ArrayList<ExactKnowledge>();
        for (var file : array(plan, "packages")) {
            String name = text(file);
            if (!name.matches("[a-z0-9.-]+\\.json")) throw conflict();
            exact.add(exact(seedBase, frozen("packages/" + name), "pkg."));
        }
        return exact;
    }

    private JsonNode frozen(String name) {
        try (var stream = new ClassPathResource("seed/" + name).getInputStream()) {
            return json.readTree(stream);
        } catch (IOException failure) {
            throw new BusinessException(PublicationErrorCode.INCOMPLETE);
        }
    }

    private static String ref(ExactKnowledge exact) {
        return exact.knowledgeId() + "@" + exact.version();
    }

    private static ExactKnowledge exact(long sequence, JsonNode value, String prefix) {
        String stable = text(value, "id");
        if (!stable.startsWith(prefix)) throw invalid();
        return parse(sequence, stable + "@" + sequence(value, "version"));
    }

    private static ExactKnowledge parse(long sequence, String value) {
        try {
            return ExactKnowledge.parseReference(sequence, value);
        } catch (ValidationException invalid) {
            throw invalid();
        }
    }

    private static long sequence(JsonNode source, String key) {
        var value = source.path(key);
        if (!value.isIntegralNumber() || !value.canConvertToLong()) throw invalid();
        try {
            return ExactKnowledge.parseNumber(value.asString());
        } catch (ValidationException invalid) {
            throw invalid();
        }
    }

    private static Map<String, Long> identifiers(List<Reference> references) {
        var lookup = new HashMap<String, Long>();
        for (var row : references) {
            if (lookup.putIfAbsent(row.exact(), row.id()) != null) throw conflict();
        }
        return lookup;
    }

    private static JsonNode array(JsonNode value, String key) {
        var result = value.path(key);
        if (!result.isArray()) throw invalid();
        return result;
    }

    private static String text(JsonNode node, String key) {
        return text(node.path(key));
    }

    private static String text(JsonNode node) {
        if (!node.isString() || node.asString().isBlank()) throw invalid();
        return node.asString();
    }

    private static String optionalText(JsonNode node, String key) {
        var value = node.path(key);
        return value.isMissingNode() ? null : text(value);
    }

    private static LocalDate date(JsonNode node, String key) {
        String value = optionalText(node, key);
        if (value == null) return null;
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException invalid) {
            throw invalid();
        }
    }

    private static String wire(JsonNode node, String key) {
        var field = node.path(key);
        return field.isMissingNode() ? null : field.toString();
    }

    private static byte[] digest(byte[] input) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(input);
        } catch (NoSuchAlgorithmException unavailable) {
            throw new SystemException(PublicationErrorCode.UNAVAILABLE, "运行环境未提供 SHA-256", unavailable);
        }
    }

    private static long require(Map<String, Long> identities, String ref) {
        Long id = identities.get(ref);
        if (id == null) throw invalid();
        return id;
    }

    private static void requireNew(Long last, long next) {
        if (last != null && last >= next) throw conflict();
    }

    private static void requireOne(int rows) {
        if (rows != 1) throw conflict();
    }

    private static BusinessException invalid() { return new BusinessException(PublicationErrorCode.INVALID_CONTENT); }
    private static BusinessException conflict() { return new BusinessException(PublicationErrorCode.CONFLICT); }

    record Counts(int relations, int packages, int retainedRelations, int retiredRelations) {}
    private record RelationChange(Relation row, JsonNode evidence) {}
    private record PackageChange(ExactKnowledge reference, JsonNode payload) {}
}
