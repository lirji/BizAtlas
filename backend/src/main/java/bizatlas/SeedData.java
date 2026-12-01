package bizatlas;

import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.DependsOn;
import org.springframework.core.io.ClassPathResource;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.util.*;
import static bizatlas.AtlasRead.number;
import java.util.function.ToIntFunction;
import java.util.stream.StreamSupport;

/** 在显式允许的环境登记研究种子。整批提交后才切换探索清单。 */
@Component
@DependsOn("flywayInitializer")
@ConditionalOnProperty(name = "bizatlas.seed.enabled", havingValue = "true")
class SeedData implements ApplicationRunner {
    static final String SPACE = "reference";
    static final String OWNER = "owner";
    static final String READER = "reader";
    private final SeedMapper db;
    private final PolicyFence policy;
    private final ObjectMapper json;
    private final AtlasMapper atlas;
    private final ReleaseSnapshots snapshots;
    private final PasswordEncoder passwords;
    private final String password;
    private final String readerPassword;

    SeedData(SeedMapper db, PolicyFence policy, AtlasMapper atlas, ReleaseSnapshots snapshots, ObjectMapper json, PasswordEncoder passwords,
             @Value("${bizatlas.seed.password}") String password,
             @Value("${bizatlas.seed.reader-password}") String readerPassword) {
        this.db = db;
        this.policy = policy;
        this.atlas = atlas;
        this.snapshots = snapshots;
        this.json = json;
        this.passwords = passwords;
        this.password = password;
        this.readerPassword = readerPassword;
    }

    /** 仅接收按序打包的发行计划。每个批次增量进入事务和不可变清单。 */
    @Override
    public void run(ApplicationArguments args) throws IOException {
        if (password.length() < 12 || readerPassword.length() < 12 || password.equals(readerPassword)) {
            throw new IllegalStateException("研究种子要求两个不同且至少 12 位的本地账号口令");
        }
        var terms = resource("terms.json");
        long sequence = 0;
        for (var plan : resource("seed/releases.json")) {
            if (plan.path("sequence").asLong() != ++sequence) throw new IllegalStateException("探索发行计划必须连续");
            apply(sequence, plan, terms);
        }
    }

    private void apply(long sequence, JsonNode plan, JsonNode terms) throws IOException {
        var batches = new ArrayList<JsonNode>();
        for (String batch : strings(plan.path("batches"))) batches.add(resource("seed/" + batch + "/batch.json"));
        var packages = new ArrayList<JsonNode>();
        for (String pack : strings(plan.path("packages"))) packages.add(resource("seed/packages/" + pack));
        var catalog = resource("seed/" + t(plan, "catalog"));
        var sources = resource("seed/" + t(plan, "sources"));
        var design = json.createObjectNode();
        for (var asset : fields(plan.path("design"))) design.set(asset.getKey(), resource("seed/" + asset.getValue().asText()));
        validate(batches, packages);

        // 保留首发摘要口径，识别已运行 0.1 环境的回执。
        var digestInput = json.createArrayNode().add(catalog).add(sources).add(terms);
        batches.forEach(digestInput::add);
        packages.forEach(digestInput::add);
        if (!design.isEmpty()) digestInput.add(design);
        String digest = HexFormat.of().formatHex(sha(digestInput.toString()));
        boolean changed = policy.installSeed(() -> {
            String previous = db.receipt(sequence);
            if (digest.equals(previous)) return false;
            if (previous != null) throw new IllegalStateException("已登记的探索发行输入发生变更 R" + sequence
                    + "，数据库摘要 " + previous + "，当前构建摘要 " + digest);
            create(sequence, batches, packages, catalog, sources, terms, design, digest);
            return true;
        });
        var logger = LoggerFactory.getLogger(getClass());
        if (changed) logger.info("已建立研究种子探索发行 #{}", sequence);
        else logger.info("研究种子回执已存在，复用原发行 #{}", sequence);
    }

    private void validate(List<JsonNode> batches, List<JsonNode> packages) throws IOException {
        var schemas = new HashMap<String, String>();
        for (String name : List.of("card", "batch", "package")) {
            try (var stream = new ClassPathResource("exchange/knowledge-" + name + ".schema.json").getInputStream()) {
                schemas.put("https://bizatlas.local/knowledge-" + name + ".schema.json",
                        new String(stream.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        var schemaRegistry = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12, builder -> builder.schemas(schemas));
        for (var data : List.of(batches, packages)) {
            String kind = data == batches ? "batch" : "package";
            var schema = schemaRegistry.getSchema(com.networknt.schema.SchemaLocation.of("https://bizatlas.local/knowledge-" + kind + ".schema.json"));
            for (var node : data) {
                var errors = schema.validate(node);
                if (!errors.isEmpty()) throw new IllegalStateException("种子交换校验失败 " + errors.getFirst());
            }
        }
    }

    private void create(long sequence, List<JsonNode> batches, List<JsonNode> packages, JsonNode catalog, JsonNode sources,
                        JsonNode termData, JsonNode design, String digest) {
        long owner;
        long space;
        Map<String, Object> previousHead = null;
        if (sequence == 1) {
            owner = insert(db::account, "login_key", OWNER, "person_key", "local-owner", "password_hash", passwords.encode(password));
            long reader = insert(db::account, "login_key", READER, "person_key", "local-reader", "password_hash", passwords.encode(readerPassword));
            space = insert(db::workspace, "workspace_key", SPACE, "space_type", "REFERENCE", "name", "BizAtlas 研究知识库");
            db.grant(row("workspace_id", space, "account_id", owner, "role_code", "ADMIN"));
            db.grant(row("workspace_id", space, "account_id", reader, "role_code", "READER"));
        } else {
            var access = policy.require(OWNER, SPACE);
            if (!access.admin()) throw ApiError.forbidden();
            space = access.id();
            owner = Objects.requireNonNull(db.accountId(OWNER));
            var head = atlas.release(space, "EXPLORE", null);
            long headSequence = number(head, "sequence");
            if (headSequence >= ReleaseSnapshots.FIRST_ONLINE && db.receipt(sequence - 1) != null) {
                previousHead = head;
            } else if (headSequence != sequence - 1) {
                throw new IllegalStateException("当前探索发行与计划前序不符 " + sequence);
            }
        }
        long taxonomy = insert(db::taxonomy, "version_key", catalog.path("version").asText());
        var termIds = new HashMap<String, Long>();
        var domainIds = new HashMap<String, Long>();
        for (var topic : fields(catalog.path("topics"))) {
            String code = topic.getKey();
            termIds.put("topic:" + code, insert(db::term, "taxonomy_id", taxonomy, "dimension", "topic",
                    "term_code", code, "label", t(topic.getValue(), "title"), "definition", t(topic.getValue(), "scope")));
            for (var domain : fields(topic.getValue().path("domains"))) {
                domainIds.computeIfAbsent(domain.getKey(), key -> insert(db::term, "taxonomy_id", taxonomy,
                        "dimension", "domain", "term_code", key, "label", t(domain.getValue(), "title"),
                        "definition", t(domain.getValue(), "definition")));
            }
        }
        domainIds.forEach((code, id) -> termIds.put("domain:" + code, id));
        for (var dimension : fields(catalog.path("classification"))) {
            for (var value : dimension.getValue()) {
                String code = value.asText();
                termIds.put(dimension.getKey() + ":" + code, insert(db::term, "taxonomy_id", taxonomy,
                        "dimension", dimension.getKey(), "term_code", code, "label", FacetLabels.label(code), "definition", ""));
            }
        }
        for (var term : termData) {
            long id = insert(db::term, "taxonomy_id", taxonomy, "dimension", "term", "term_code", t(term, "code"),
                    "label", t(term, "label"), "definition", t(term, "definition"), "domain_association_id", domainIds.get(t(term, "domain")));
            for (var alias : term.path("aliases")) {
                db.alias(row("term_id", id, "normalized_alias", normalize(alias.asText()), "display_alias", alias.asText()));
            }
        }
        var sourceIds = new HashMap<String, Long>();
        for (var source : fields(sources)) {
            var metadata = source.getValue();
            var existing = db.existingSource(space, source.getKey());
            if (existing != null) verifyPayload(existing, metadata, source.getKey());
            sourceIds.put(source.getKey(), existing == null ? insert(db::source, "workspace_id", space, "source_key", source.getKey(),
                    "revision_no", 1, "metadata", metadata.toString(), "access_state",
                    "PUBLIC".equals(t(metadata, "access")) ? "ALLOWED" : "PENDING") : id(existing));
        }

        long manifest = insert(db::manifest, "workspace_id", space, "channel", "EXPLORE",
                "sequence_no", sequence, "taxonomy_id", taxonomy, "author_id", owner);
        var versions = new LinkedHashMap<String, Long>();
        var identities = new HashMap<String, Long>();
        var selected = new LinkedHashMap<String, JsonNode>();
        for (var batch : batches) for (var card : batch.path("cards")) {
            selected.merge(t(card, "id"), card,
                    (previous, next) -> previous.path("version").asLong() >= next.path("version").asLong() ? previous : next);
        }
        var activeRefs = new HashSet<String>();
        var existingBatches = new HashSet<String>();
        for (var batch : batches) {
            String batchKey = t(batch, "batchId");
            long revision = batch.path("revision").asLong();
            var stored = db.existingCollection(space, "seed.raw." + batchKey, revision);
            if (stored != null) {
                verifyPayload(stored, batch, batchKey);
                existingBatches.add(batchKey + "@" + revision);
            }
            for (var card : batch.path("cards")) {
                String key = t(card, "id");
                long item = identities.computeIfAbsent(key, ignored -> itemId(space, key, t(card, "type")));
                var existing = db.existingCard(item, card.path("version").asLong());
                long version;
                if (existing == null) {
                    version = writeCard(card, item, taxonomy, owner, termIds, sourceIds);
                    decision(space, "CARD", version, owner);
                } else {
                    verifyDigest(existing, sha(card.toString()), ref(card));
                    version = id(existing);
                }
                if (versions.putIfAbsent(ref(card), version) != null) throw new IllegalStateException("重复知识版本 " + ref(card));
                // 每份发行只选择一个知识版本，旧稿保留在其原发行和知识仓库。
                if (ref(selected.get(key)).equals(ref(card))) {
                    activeRefs.add(ref(card));
                    db.releaseCard(row("manifest_id", manifest, "item_id", item, "version_id", version));
                }
            }
            if (stored == null) insert(db::collection, "workspace_id", space, "collection_key", "seed.raw." + batchKey, "version_no", revision,
                    "taxonomy_id", taxonomy, "kind", "SET", "title", batchKey, "payload", batch.toString());
        }
        var relations = new HashMap<String, Long>();
        for (var batch : batches) {
            var local = new HashMap<String, String>();
            batch.path("cards").forEach(card -> local.put(t(card, "id"), ref(card)));
            for (var edge : batch.path("relations")) {
                String from = exact(t(edge, "source"), local);
                String to = exact(t(edge, "target"), local);
                var signature = sha(json.writeValueAsString(List.of(from, to, t(edge, "type"), edge.path("conditions"))));
                var existing = db.existingRelation(space, t(edge, "id"), edge.path("version").asLong());
                long id;
                if (existing == null) {
                    id = insert(db::relation, "workspace_id", space, "stable_id", t(edge, "id"), "version_no", edge.path("version").asLong(),
                        "source_vid", required(versions, from), "target_vid", required(versions, to),
                        "source_endpoint", t(edge, "source"), "target_endpoint", t(edge, "target"),
                        "type_code", t(edge, "type"), "declared_state", t(edge, "state"), "declared_level", t(edge, "evidenceLevel"),
                        "reason", t(edge, "reason"), "condition_json", wire(edge, "conditions"),
                        "is_primary", edge.has("primary") ? edge.path("primary").asBoolean() : null, "strength", t(edge, "strength"),
                        "inherit_paths", wire(edge, "inherit"), "override_paths", wire(edge, "override"), "from_day", t(edge, "effectiveFrom"),
                        "until_day", t(edge, "effectiveUntil"), "assertion_sha", signature);
                    evidence(edge, null, id, sourceIds);
                    decision(space, "RELATION", id, owner);
                } else {
                    // 精确关系复用其原批次回执，禁止在另一个批次借用同一断言版本。
                    if (!existingBatches.contains(t(batch, "batchId") + "@" + batch.path("revision").asLong())) {
                        throw new IllegalStateException("已存在的关系必须通过原始批次复用 " + ref(edge));
                    }
                    verifyDigest(existing, signature, ref(edge));
                    if (AtlasRead.number(existing, "sourceVid") != required(versions, from)
                            || AtlasRead.number(existing, "targetVid") != required(versions, to)) {
                        throw new IllegalStateException("历史关系端点不符 " + ref(edge));
                    }
                    id = id(existing);
                }
                if (relations.putIfAbsent(ref(edge), id) != null) throw new IllegalStateException("重复关系版本 " + ref(edge));
                // 精确端点替换后，旧关系仅在原发行可读。新端点须提交新关系版本。
                if (activeRefs.contains(from) && activeRefs.contains(to)) {
                    db.releaseRelation(row("manifest_id", manifest, "relation_id", id, "assertion_sha", signature));
                }
            }
        }
        long catalogId = insert(db::collection, "workspace_id", space, "collection_key", "catalog.atlas", "version_no", sequence,
                "taxonomy_id", taxonomy, "kind", "CATALOG", "title", "八专题业务目录", "payload", catalog.toString());
        db.releaseCollection(row("manifest_id", manifest, "collection_id", catalogId));
        if (!design.isEmpty()) {
            long designId = insert(db::collection, "workspace_id", space, "collection_key", "design.reference", "version_no", sequence,
                    "taxonomy_id", taxonomy, "kind", "SET", "title", "探索发行设计参考", "payload", design.toString());
            db.releaseCollection(row("manifest_id", manifest, "collection_id", designId));
        }
        savePackages(packages, space, taxonomy, versions, relations);
        insert(db::collection, "workspace_id", space, "collection_key", "seed.receipt", "version_no", sequence,
                "taxonomy_id", taxonomy, "kind", "SET", "title", "一次性探索初始化回执",
                "payload", json.writeValueAsString(Map.of("digest", digest, "manifest", manifest)));
        if (previousHead != null) {
            // 文件发行本身保留原始输入，使用端指向同时包含网页条目的新快照。
            long oldSequence = number(previousHead, "sequence");
            manifest = snapshots.extend(space, owner, manifest, taxonomy, oldSequence, number(previousHead, "id"), null).id();
        }
        snapshots.setHead(space, manifest);
    }

    private long writeCard(JsonNode card, long item, long taxonomy, long owner, Map<String, Long> terms, Map<String, Long> sources) {
        var hash = sha(card.toString());
        long id = insert(db::card, "item_id", item, "version_no", card.path("version").asLong(), "taxonomy_id", taxonomy,
                "title", t(card, "title"), "summary", t(card, "summary"), "scope_text", t(card, "scope"), "owner_label", t(card, "owner"),
                "author_account_id", owner, "declared_state", t(card, "state"), "body", wire(card, "body"),
                "wire_classification", wire(card, "classification"), "applicability", wire(card, "applicability"),
                "generation", wire(card, "generation"), "content_sha", hash);
        var searchText = new StringJoiner(" ").add(t(card, "summary"));
        card.path("body").forEach(value -> searchText.add(value.isTextual() ? value.asText() : value.toString()));
        db.search(row("version_id", id, "input_sha", hash, "title", t(card, "title"), "search_text", searchText.toString()));
        for (var facet : fields(card.path("classification"))) {
            String dimension = facet.getKey().equals("relatedDomains") ? "domain" : facet.getKey();
            for (String code : strings(facet.getValue())) {
                db.facet(row("version_id", id, "term_id", required(terms, dimension + ":" + code),
                        "is_primary", facet.getKey().equals("domain")));
            }
        }
        int position = 0;
        for (var claim : card.path("claims")) {
            long claimId = insert(db::claim, "version_id", id, "claim_key", t(claim, "id"), "position", position++,
                    "kind", t(claim, "kind"), "claim_text", t(claim, "text"), "declared_level", t(claim, "level"));
            evidence(claim, claimId, null, sources);
        }
        return id;
    }

    private void evidence(JsonNode value, Long claim, Long relation, Map<String, Long> sources) {
        int position = 0;
        for (var evidence : value.path("evidence")) {
            db.evidence(row("claim_id", claim, "relation_id", relation, "source_id", required(sources, t(evidence, "source")),
                    "position", position++, "locator", t(evidence, "locator"), "stance", t(evidence, "stance")));
        }
    }

    private void decision(long space, String kind, long target, long owner) {
        db.decision(row("workspace_id", space, "target_kind", kind, "target_pk", target, "decision", "EXPLORATION_ALLOWED",
                "actor_id", owner, "actor_person_key", "local-owner", "reason", "显式本地研究种子初始化授权，限探索频道"));
    }

    private void savePackages(List<JsonNode> packs, long space, long taxonomy, Map<String, Long> cards, Map<String, Long> relations) {
        var ids = new HashMap<String, Long>();
        var added = new HashSet<String>();
        for (var pack : packs) {
            var existing = db.existingCollection(space, t(pack, "id"), pack.path("version").asLong());
            if (existing == null) {
                ids.put(ref(pack), insert(db::collection, "workspace_id", space, "collection_key", t(pack, "id"),
                        "version_no", pack.path("version").asLong(), "taxonomy_id", taxonomy, "kind", "PACKAGE",
                        "title", t(pack, "title"), "payload", pack.toString()));
                added.add(ref(pack));
            } else {
                verifyPayload(existing, pack, ref(pack));
                ids.put(ref(pack), id(existing));
            }
        }
        for (var pack : packs) {
            if (!added.contains(ref(pack))) continue;
            long id = ids.get(ref(pack));
            int position = 0;
            for (var member : pack.path("members")) {
                entry(id, position++, "CARD", t(member, "ref"), required(cards, t(member, "ref")), null, null, t(member, "role"), t(member, "reason"));
            }
            for (var edge : pack.path("relations")) {
                entry(id, position++, "RELATION", edge.asText(), null, required(relations, edge.asText()), null, null, null);
            }
            for (var dependency : pack.path("dependsOn")) {
                entry(id, position++, "DEPENDENCY", dependency.asText(), null, null, required(ids, dependency.asText()), null, null);
            }
        }
    }

    private void entry(long id, int position, String kind, String label, Long card, Long relation, Long dependency, String role, String note) {
        db.entry(row("collection_id", id, "entry_key", "member-" + position, "position", position, "label", label,
                "entry_kind", kind, "card_version_id", card, "relation_version_id", relation, "dependency_id", dependency,
                "member_role", role, "note", note));
    }

    private long insert(ToIntFunction<Map<String, Object>> insert, Object... fields) {
        var row = row(fields);
        insert.applyAsInt(row);
        return ((Number) row.get("id")).longValue();
    }

    static Map<String, Object> row(Object... fields) {
        var values = new LinkedHashMap<String, Object>();
        for (int i = 0; i < fields.length; i += 2) {
            String field = (String) fields[i];
            if (fields[i + 1] != null || Set.of("nextCursor", "parentKey").contains(field)) values.put(field, fields[i + 1]);
        }
        return values;
    }

    static String t(JsonNode node, String key) { return node.hasNonNull(key) ? node.path(key).asText() : null; }
    static String wire(JsonNode node, String key) { return node.hasNonNull(key) ? node.path(key).toString() : null; }
    static List<String> strings(JsonNode node) {
        if (!node.isArray()) return node.isTextual() ? List.of(node.asText()) : List.of();
        return StreamSupport.stream(node.spliterator(), false).map(JsonNode::asText).toList();
    }
    static List<Map.Entry<String, JsonNode>> fields(JsonNode node) { return List.copyOf(node.properties()); }
    static String normalize(String value) { return Normalizer.normalize(value, Normalizer.Form.NFKC).strip().toLowerCase(Locale.ROOT); }
    static byte[] sha(String value) {
        try { return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)); }
        catch (NoSuchAlgorithmException error) { throw new IllegalStateException(error); }
    }
    private static String ref(JsonNode record) { return t(record, "id") + "@" + record.path("version").asLong(); }
    private static String exact(String ref, Map<String, String> local) {
        var value = ref.startsWith("local:") ? local.get(ref.substring(6)) : ref;
        if (value == null) throw new IllegalStateException("批次局部端点无法解析 " + ref);
        return value;
    }
    private static long required(Map<String, Long> values, String key) {
        var value = values.get(key);
        if (value == null) throw new IllegalStateException("种子引用无法解析 " + key);
        return value;
    }

    private JsonNode resource(String file) throws IOException {
        try (var input = new ClassPathResource(file).getInputStream()) { return json.readTree(input); }
    }

    private long itemId(long space, String key, String type) {
        var existing = db.existingItem(space, key);
        if (existing == null) return insert(db::item, "workspace_id", space, "stable_id", key, "type_code", type);
        if (!type.equals(existing.get("kind"))) throw new IllegalStateException("知识身份类型发生变更 " + key);
        return id(existing);
    }

    private long id(Map<String, Object> value) { return AtlasRead.number(value, "id"); }

    private void verifyPayload(Map<String, Object> stored, JsonNode value, String key) {
        if (!json.readTree((String) stored.get("payload")).equals(value)) throw new IllegalStateException("已冻结载荷不能改写 " + key);
    }

    private void verifyDigest(Map<String, Object> stored, byte[] value, String key) {
        if (!HexFormat.of().formatHex(value).equalsIgnoreCase((String) stored.get("digest"))) {
            throw new IllegalStateException("已冻结内容摘要不符 " + key);
        }
    }
}
