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
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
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
    private final PasswordEncoder passwords;
    private final String password;
    private final String readerPassword;

    SeedData(SeedMapper db, PolicyFence policy, ObjectMapper json, PasswordEncoder passwords,
             @Value("${bizatlas.seed.password}") String password,
             @Value("${bizatlas.seed.reader-password}") String readerPassword) {
        this.db = db;
        this.policy = policy;
        this.json = json;
        this.passwords = passwords;
        this.password = password;
        this.readerPassword = readerPassword;
    }

    /** 初始化只接收应用打包的权威种子。重复启动检查完整输入摘要。 */
    @Override
    public void run(ApplicationArguments args) throws IOException {
        var resolver = new PathMatchingResourcePatternResolver();
        var batches = resources(resolver, "classpath*:seed/*/batch.json");
        var packages = resources(resolver, "classpath*:seed/packages/*.json");
        var catalog = resource("seed/catalogs/index.json");
        var sources = resource("seed/sources/registry.json");
        var terms = resource("terms.json");
        validate(batches, packages);
        if (password.length() < 12 || readerPassword.length() < 12 || password.equals(readerPassword)) {
            throw new IllegalStateException("研究种子要求两个不同且至少 12 位的本地账号口令");
        }
        var digestInput = json.createArrayNode().add(catalog).add(sources).add(terms);
        batches.forEach(digestInput::add);
        packages.forEach(digestInput::add);
        String digest = HexFormat.of().formatHex(sha(digestInput.toString()));
        var result = policy.change(() -> {
            // 在栅栏锁内比对回执，两个引导进程也只会建立一次发行。
            String previous = db.receipt();
            if (digest.equals(previous)) return null;
            if (previous != null) throw new IllegalStateException("已有研究发行使用另一输入，须通过新发行迁移");
            create(batches, packages, catalog, sources, terms, digest);
            return digest;
        }, Objects::nonNull);
        LoggerFactory.getLogger(getClass()).info(result == null ? "研究种子回执已存在，复用原发行" : "已建立研究种子探索发行");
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

    private void create(List<JsonNode> batches, List<JsonNode> packages, JsonNode catalog, JsonNode sources,
                        JsonNode termData, String digest) {
        long owner = insert(db::account, "login_key", OWNER, "person_key", "local-owner", "password_hash", passwords.encode(password));
        long reader = insert(db::account, "login_key", READER, "person_key", "local-reader", "password_hash", passwords.encode(readerPassword));
        long space = insert(db::workspace, "workspace_key", SPACE, "space_type", "REFERENCE", "name", "BizAtlas 研究知识库");
        db.grant(row("workspace_id", space, "account_id", owner, "role_code", "ADMIN"));
        db.grant(row("workspace_id", space, "account_id", reader, "role_code", "READER"));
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
            sourceIds.put(source.getKey(), insert(db::source, "workspace_id", space, "source_key", source.getKey(),
                    "revision_no", 1, "metadata", metadata.toString(), "access_state",
                    "PUBLIC".equals(t(metadata, "access")) ? "ALLOWED" : "PENDING"));
        }

        long manifest = insert(db::manifest, "workspace_id", space, "channel", "EXPLORE",
                "sequence_no", 1, "taxonomy_id", taxonomy, "author_id", owner);
        var versions = new LinkedHashMap<String, Long>();
        var identities = new HashMap<String, Long>();
        for (var batch : batches) {
            for (var card : batch.path("cards")) {
                String key = t(card, "id");
                long item = identities.computeIfAbsent(key, id -> insert(db::item, "workspace_id", space, "stable_id", id, "type_code", t(card, "type")));
                long version = writeCard(card, item, taxonomy, owner, termIds, sourceIds);
                if (versions.putIfAbsent(ref(card), version) != null) throw new IllegalStateException("重复知识版本 " + ref(card));
                db.releaseCard(row("manifest_id", manifest, "item_id", item, "version_id", version));
                decision(space, "CARD", version, owner);
            }
            insert(db::collection, "workspace_id", space, "collection_key", "seed.raw." + t(batch, "batchId"), "version_no", 1,
                    "taxonomy_id", taxonomy, "kind", "SET", "title", t(batch, "batchId"), "payload", batch.toString());
        }
        var relations = new HashMap<String, Long>();
        for (var batch : batches) {
            var local = new HashMap<String, String>();
            batch.path("cards").forEach(card -> local.put(t(card, "id"), ref(card)));
            for (var edge : batch.path("relations")) {
                String from = exact(t(edge, "source"), local);
                String to = exact(t(edge, "target"), local);
                var signature = sha(json.writeValueAsString(List.of(from, to, t(edge, "type"), edge.path("conditions"))));
                long id = insert(db::relation, "workspace_id", space, "stable_id", t(edge, "id"), "version_no", edge.path("version").asLong(),
                        "source_vid", required(versions, from), "target_vid", required(versions, to),
                        "source_endpoint", t(edge, "source"), "target_endpoint", t(edge, "target"),
                        "type_code", t(edge, "type"), "declared_state", t(edge, "state"), "declared_level", t(edge, "evidenceLevel"),
                        "reason", t(edge, "reason"), "condition_json", wire(edge, "conditions"),
                        "is_primary", edge.has("primary") ? edge.path("primary").asBoolean() : null, "strength", t(edge, "strength"),
                        "inherit_paths", wire(edge, "inherit"), "override_paths", wire(edge, "override"), "from_day", t(edge, "effectiveFrom"),
                        "until_day", t(edge, "effectiveUntil"), "assertion_sha", signature);
                if (relations.putIfAbsent(ref(edge), id) != null) throw new IllegalStateException("重复关系版本 " + ref(edge));
                evidence(edge, null, id, sourceIds);
                db.releaseRelation(row("manifest_id", manifest, "relation_id", id, "assertion_sha", signature));
                decision(space, "RELATION", id, owner);
            }
        }
        long catalogId = insert(db::collection, "workspace_id", space, "collection_key", "catalog.atlas", "version_no", 1,
                "taxonomy_id", taxonomy, "kind", "CATALOG", "title", "八专题业务目录", "payload", catalog.toString());
        db.releaseCollection(row("manifest_id", manifest, "collection_id", catalogId));
        savePackages(packages, space, taxonomy, versions, relations);
        insert(db::collection, "workspace_id", space, "collection_key", "seed.receipt", "version_no", 1,
                "taxonomy_id", taxonomy, "kind", "SET", "title", "一次性探索初始化回执",
                "payload", json.writeValueAsString(Map.of("digest", digest, "manifest", manifest)));
        db.head(row("workspace_id", space, "channel", "EXPLORE", "manifest_id", manifest));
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
        for (var pack : packs) {
            ids.put(ref(pack), insert(db::collection, "workspace_id", space, "collection_key", t(pack, "id"),
                    "version_no", pack.path("version").asLong(), "taxonomy_id", taxonomy, "kind", "PACKAGE",
                    "title", t(pack, "title"), "payload", pack.toString()));
        }
        for (var pack : packs) {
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

    private List<JsonNode> resources(PathMatchingResourcePatternResolver resolver, String pattern) throws IOException {
        var files = resolver.getResources(pattern);
        Arrays.sort(files, Comparator.comparing(org.springframework.core.io.Resource::getDescription));
        var nodes = new ArrayList<JsonNode>();
        for (var file : files) {
            try (var input = file.getInputStream()) { nodes.add(json.readTree(input)); }
        }
        if (nodes.isEmpty()) throw new IllegalStateException("种子资源没有打包 " + pattern);
        return nodes;
    }
}
