package bizatlas.publication;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Pattern;

import com.networknt.schema.Schema;
import com.networknt.schema.SchemaLocation;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import bizatlas.common.ApiError;
import bizatlas.draft.DraftContent;
import bizatlas.identity.PolicyFence;
import bizatlas.knowledge.AtlasRead;
import bizatlas.knowledge.EvidenceLevel;

import static bizatlas.common.ContentDigest.sha256;
import static bizatlas.common.JsonFields.fields;
import static bizatlas.common.JsonFields.strings;
import static bizatlas.common.JsonFields.textField;
import static bizatlas.common.Rows.number;
import static bizatlas.common.Rows.row;
import static bizatlas.knowledge.KnowledgeIds.ONLINE_PREFIX;

/** 有界交换导入。逐条原子保存草稿和回执，断开后可从冻结选集恢复。 */
@Service
class EditorImports {
    private static final int MAX_ROWS = 50;
    private static final int MAX_BYTES = 512 * 1024;
    private static final Pattern BATCH_KEY = Pattern.compile("batch\\.[a-z][a-z0-9-]{0,183}");
    private static final Pattern FENCE = Pattern.compile("(?ms)^(`{3}|~{3})json[ \\t]*\\R(.*?)^\\1[ \\t]*(?:\\R|$)");
    private static final Set<String> ENVELOPE = Set.of("batchId", "revision", "schemaVersion", "taxonomyVersion", "cards", "relations");
    private static final Set<String> SIMPLE_CLASSIFICATION = Set.of("topic", "domain");
    private static final HexFormat HEX = HexFormat.of();
    private enum BatchState {
        PREVIEW_READY("PREVIEW_READY"), RUNNING("RUNNING"), PARTIAL("PARTIAL"), COMPLETED("COMPLETED");
        private final String code;
        BatchState(String code) { this.code = code; }
        String code() { return code; }
        boolean matches(String actual) { return code.equals(actual); }
    }

    private enum State {
        READY("READY"), INVALID("INVALID"), DUPLICATE("DUPLICATE"), IMPORTED("IMPORTED"), BLOCKED("BLOCKED");
        private final String code;
        State(String code) { this.code = code; }
        String code() { return code; }
    }
    record Commit(List<String> selected) {}
    record Item(String itemKey, String state, String code, String pointer, String draftId) {}
    record Receipt(String batchId, long revision, String state, String previewEtag, List<Item> items, String nextCursor) {}
    private record Validation(State state, String code, String pointer, String draft) {}

    private final ImportMapper imports;
    private final DraftEditor editor;
    private final AtlasRead atlas;
    private final SeedMapper seed;
    private final PolicyFence policy;
    private final ObjectMapper json;
    private final Schema cardSchema;

    EditorImports(ImportMapper imports, DraftEditor editor, AtlasRead atlas, SeedMapper seed,
                  PolicyFence policy, ObjectMapper json) throws IOException {
        this.imports = imports;
        this.editor = editor;
        this.atlas = atlas;
        this.seed = seed;
        this.policy = policy;
        this.json = json;
        String card = new ClassPathResource("exchange/knowledge-card.schema.json").getContentAsString(StandardCharsets.UTF_8);
        String location = "https://bizatlas.local/card";
        this.cardSchema = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12,
                builder -> builder.schemas(Map.of(location, card))).getSchema(SchemaLocation.of(location));
    }

    Receipt preview(String login, String workspace, String command, byte[] bytes) {
        commandKey(command);
        if (bytes.length == 0 || bytes.length > MAX_BYTES) throw ApiError.invalid(PublicationErrorCode.IMPORT_SIZE);
        String raw = new String(bytes, StandardCharsets.UTF_8);
        if (!Arrays.equals(raw.getBytes(StandardCharsets.UTF_8), bytes) || raw.startsWith("\ufeff")) {
            throw ApiError.invalid(PublicationErrorCode.IMPORT_UTF8);
        }
        JsonNode data = parse(raw);
        String name = textField(data, "batchId");
        long revision = data.path("revision").asLong();
        byte[] input = sha256(canonical(data));
        return policy.change(() -> {
            var scope = scope(login, workspace, name, revision);
            var previous = imports.byCommand(scope, command);
            if (previous == null) previous = imports.batch(scope);
            if (previous != null) {
                if (!HEX.formatHex(input).equals(previous.inputHex())) throw conflict();
                return receipt(previous);
            }
            var taxonomy = catalog(scope.space());
            byte[] preview = sha256(HEX.formatHex(input) + ":" + textField(taxonomy, "version"));
            var record = row("space", scope.space(), "actor", scope.actor(), "batch", name, "revision", revision,
                    "input", input, "preview", preview, "command", command, "artifact", "mysql:" + HEX.formatHex(sha256(raw)),
                    "payload", data.toString(), "raw", raw);
            imports.create(record);
            long id = number(record, "id");
            var seen = new HashSet<String>();
            int position = 0;
            for (var card : data.path("cards")) {
                String path = "/cards/" + position;
                String key = card.path("id").isTextual() && card.path("id").asText().length() <= 191
                        && card.path("version").isIntegralNumber() ? textField(card, "id") + "@" + card.path("version").asText() : path;
                byte[] digest = sha256(canonical(card));
                Validation result;
                if (!seen.add(key)) {
                    key = path;
                    result = new Validation(State.INVALID, "DUPLICATE_INPUT_ITEM", path, null);
                } else {
                    result = validateCard(scope, card, taxonomy, key, path, digest);
                }
                add(id, position++, key, digest, result);
            }
            int relation = 0;
            for (var ignored : data.path("relations")) {
                String path = "/relations/" + relation++;
                add(id, position++, path, null, new Validation(State.BLOCKED, "RELATION_REVIEW_REQUIRED", path, null));
            }
            return receipt(require(scope));
        }, ignored -> false);
    }

    Receipt read(String login, String workspace, String name, long revision) {
        return policy.protect(epoch -> receipt(require(scope(login, workspace, name, revision))));
    }

    Receipt commit(String login, String workspace, String name, long revision, String etag, String command, Commit request) {
        commandKey(command);
        if (request == null || request.selected() == null || request.selected().isEmpty() || request.selected().size() > MAX_ROWS
                || request.selected().stream().anyMatch(Objects::isNull)) throw ApiError.invalid(PublicationErrorCode.IMPORT_SELECTION);
        var keys = new TreeSet<>(request.selected());
        if (keys.size() != request.selected().size()) throw ApiError.invalid(PublicationErrorCode.IMPORT_DUPLICATE_SELECTION);
        byte[] selection = sha256(json.writeValueAsString(keys));
        policy.change(() -> {
            var scope = scope(login, workspace, name, revision);
            var batch = require(scope);
            if (!tag(batch).equals(etag)) throw conflict();
            if (BatchState.PREVIEW_READY.matches(batch.status())) {
                var items = imports.items(batch.id());
                var allowed = items.stream().filter(item -> State.READY.code().equals(item.state()))
                        .map(ImportMapper.Entry::itemKey).toList();
                if (!allowed.containsAll(keys)) throw ApiError.invalid(PublicationErrorCode.IMPORT_UNAVAILABLE_SELECTION);
                if (imports.begin(batch.id(), command, selection, json.writeValueAsString(keys)) != 1) throw conflict();
            } else if (!HEX.formatHex(selection).equals(batch.selectionHex())) {
                throw conflict();
            }
            return batch.id();
        }, ignored -> false);
        return resume(login, workspace, name, revision);
    }

    /** 每条写入同一事务。进程中止时已写条目被跳过，其余仍可安全重试。 */
    Receipt resume(String login, String workspace, String name, long revision) {
        var plan = policy.protect(epoch -> {
            var batch = require(scope(login, workspace, name, revision));
            if (BatchState.PREVIEW_READY.matches(batch.status())) throw conflict();
            return batch;
        });
        if (!BatchState.RUNNING.matches(plan.status())) return policy.protect(epoch -> receipt(require(scope(login, workspace, name, revision))));
        var selected = new HashSet<>(strings(json.readTree(plan.plan())));
        var payload = json.readTree(plan.payload()).path("cards");
        var entries = policy.protect(epoch -> imports.items(require(scope(login, workspace, name, revision)).id()));
        for (var entry : entries) {
            if (!selected.contains(entry.itemKey()) || !State.READY.code().equals(entry.state())) continue;
            policy.change(() -> {
                var scope = scope(login, workspace, name, revision);
                var batch = require(scope);
                var current = imports.items(batch.id()).get(entry.position());
                if (!State.READY.code().equals(current.state())) return false;
                var card = payload.get(entry.position());
                var validation = validateCard(scope, card, catalog(scope.space()), entry.itemKey(), entry.pointer(), HEX.parseHex(entry.digestHex()));
                if (validation.state() != State.READY) {
                    imports.save(entry.id(), validation.state().code(), validation.code(), validation.draft());
                    return false;
                }
                String draft = UUID.nameUUIDFromBytes((scope.space() + ":" + scope.actor() + ":" + entry.itemKey())
                        .getBytes(StandardCharsets.UTF_8)).toString();
                editor.save(login, workspace, draft, new DraftEditor.Save(0, null, content(card)));
                if (imports.save(entry.id(), State.IMPORTED.code(), null, draft) != 1) throw conflict();
                return true;
            }, ignored -> false);
        }
        return policy.change(() -> {
            var batch = require(scope(login, workspace, name, revision));
            boolean leftovers = imports.items(batch.id()).stream().anyMatch(item ->
                    !Set.of(State.IMPORTED.code(), State.DUPLICATE.code()).contains(item.state()));
            imports.finish(batch.id(), (leftovers ? BatchState.PARTIAL : BatchState.COMPLETED).code());
            return receipt(require(scope(login, workspace, name, revision)));
        }, ignored -> false);
    }

    private JsonNode parse(String raw) {
        var fenced = FENCE.matcher(raw);
        String input = raw.stripLeading().startsWith("{") ? raw : (fenced.find() ? fenced.group(2) : "");
        if (!raw.stripLeading().startsWith("{") && fenced.find()) throw ApiError.invalid(PublicationErrorCode.IMPORT_MARKDOWN_FENCE);
        try {
            var value = json.reader().with(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                    .with(tools.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(input);
            if (!value.isObject() || !new HashSet<>(value.propertyNames()).equals(ENVELOPE) || !value.path("schemaVersion").isIntegralNumber()
                    || value.path("schemaVersion").asInt() != 1 || !value.path("revision").isIntegralNumber()
                    || value.path("revision").asLong() < 1 || value.path("revision").asLong() > 4_294_967_295L
                    || !value.path("batchId").isTextual() || !BATCH_KEY.matcher(value.path("batchId").asText()).matches()
                    || !value.path("taxonomyVersion").isTextual() || !value.path("cards").isArray() || value.path("cards").isEmpty()
                    || !value.path("relations").isArray() || value.path("cards").size() + value.path("relations").size() > MAX_ROWS) {
                throw ApiError.invalid(PublicationErrorCode.IMPORT_ENVELOPE);
            }
            return value;
        } catch (tools.jackson.core.JacksonException invalid) {
            throw ApiError.invalid(PublicationErrorCode.IMPORT_JSON);
        }
    }

    private Validation validateCard(ImportMapper.Key scope, JsonNode card, JsonNode taxonomy, String key, String path, byte[] digest) {
        var errors = cardSchema.validate(card);
        if (!errors.isEmpty()) return new Validation(State.INVALID, "SCHEMA_INVALID",
                path + errors.getFirst().getInstanceLocation(), null);
        var prior = imports.prior(scope, key);
        if (prior != null) {
            return HEX.formatHex(digest).equals(prior.digestHex())
                    ? new Validation(State.DUPLICATE, null, path, prior.draftId())
                    : new Validation(State.BLOCKED, "VERSION_CONFLICT", path, null);
        }
        String id = card.path("id").asText();
        if (id.startsWith(ONLINE_PREFIX) || seed.existingItem(scope.space(), id) != null) {
            return new Validation(State.BLOCKED, "EXISTING_KNOWLEDGE_REVIEW_REQUIRED", path + "/id", null);
        }
        if (card.path("version").asLong() != 1 || card.has("applicability") || card.has("generation")
                || !SIMPLE_CLASSIFICATION.containsAll(card.path("classification").propertyNames())
                || card.path("claims").valueStream().anyMatch(c -> !EvidenceLevel.E0.matches(textField(c, "level")) || c.has("evidence") ||
                    !"DESIGN_ADVICE".equals(textField(c, "kind")) || !Objects.equals(textField(c, "text"), textField(card, "summary")))) {
            return new Validation(State.BLOCKED, "GOVERNANCE_REVIEW_REQUIRED", path, null);
        }
        var candidate = content(card);
        if (!taxonomy.path("topics").path(candidate.topic()).path("domains").has(candidate.domain())) {
            return new Validation(State.INVALID, "TAXONOMY_TERM_MISSING", path + "/classification", null);
        }
        if (card.path("body").valueStream().anyMatch(field -> !field.isTextual())) {
            return new Validation(State.BLOCKED, "STRUCTURED_FIELD_REVIEW_REQUIRED", path + "/body", null);
        }
        try {
            editor.checked(candidate);
        } catch (ApiError.Problem invalid) {
            return new Validation(State.INVALID, "EDITOR_FIELD_INVALID", path, null);
        }
        return new Validation(State.READY, null, path, null);
    }

    private DraftContent content(JsonNode card) {
        var classification = card.path("classification");
        var body = new TreeMap<String, String>();
        fields(card.path("body")).forEach(field -> body.put(field.getKey(), field.getValue().asText("")));
        return new DraftContent(textField(card, "title"), textField(card, "summary"), textField(card, "scope"), textField(card, "type"),
                textField(classification, "topic"), textField(classification, "domain"), body, List.of());
    }

    private String canonical(JsonNode node) {
        if (node.isObject()) {
            var values = new TreeMap<String, String>();
            fields(node).forEach(e -> values.put(e.getKey(), json.writeValueAsString(e.getKey()) + ":" + canonical(e.getValue())));
            return "{" + String.join(",", values.values()) + "}";
        }
        if (node.isArray()) return "[" + String.join(",", node.valueStream().map(this::canonical).toList()) + "]";
        return node.toString();
    }

    private JsonNode catalog(long space) {
        var head = atlas.exploreHead(space);
        if (head == null) throw ApiError.missing();
        return atlas.catalogAt(space, head.id());
    }

    private ImportMapper.Key scope(String login, String workspace, String batch, long revision) {
        return new ImportMapper.Key(editor.admin(login, workspace).id(), editor.accountId(login), batch, revision);
    }

    private ImportMapper.Batch require(ImportMapper.Key scope) {
        var batch = imports.batch(scope);
        if (batch == null) throw ApiError.missing();
        return batch;
    }

    private void add(long batch, int position, String key, byte[] digest, Validation result) {
        imports.add(row("batch", batch, "position", position, "key", key, "digest", digest, "state", result.state().code(),
                "code", result.code(), "pointer", result.pointer(), "draft", result.draft()));
    }

    private Receipt receipt(ImportMapper.Batch batch) {
        var items = imports.items(batch.id()).stream().map(item ->
                new Item(item.itemKey(), item.state(), item.code(), item.pointer(), item.draftId())).toList();
        return new Receipt(batch.batchId(), batch.revision(), batch.status(), tag(batch), items, null);
    }

    private String tag(ImportMapper.Batch batch) { return "\"" + batch.previewHex() + "\""; }
    private ApiError.Problem conflict() {
        return ApiError.problem(ApiError.Code.IMPORT_PREVIEW_CONFLICT);
    }
    private void commandKey(String key) {
        if (key == null || !key.matches("[a-zA-Z0-9_-]{16,128}")) throw ApiError.invalid(PublicationErrorCode.IMPORT_COMMAND);
    }
}
