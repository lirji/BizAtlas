package bizatlas.v2.production.application;

import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Pattern;

import bizatlas.draft.DraftContentRules;
import bizatlas.v2.production.application.DraftExchange.BatchId;
import bizatlas.v2.production.application.DraftExchange.Input;
import bizatlas.v2.production.application.DraftImportStore.Batch;
import bizatlas.v2.production.application.DraftImportStore.Entry;
import bizatlas.v2.production.application.DraftImportStore.Key;
import bizatlas.v2.production.application.DraftImportStore.Upload;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static bizatlas.v2.production.application.DraftExchange.commandKey;
import static bizatlas.v2.production.application.DraftExchange.digest;
import static bizatlas.v2.production.application.DraftExchange.failure;
import static bizatlas.v2.production.application.DraftExchange.hex;

/** 在 Production 内冻结上传和选集。每项草稿、审计和回执同事务，允许断点续做。 */
@Service
@ConditionalOnProperty(name = "bizatlas.production.draft-write-enabled", havingValue = "true")
public class DraftImports {
    private static final Pattern STABLE_ID = Pattern.compile("[a-z][a-z0-9-]*(\\.[a-z][a-z0-9-]*)+");
    private static final int MAX_POINTER = 512;
    private final DraftImportStore store;
    private final DraftSaves saves;
    private final DraftReadStore reads;
    private final DraftSaveStore writes;
    private final DraftExchange exchange;
    private final ObjectMapper json;

    DraftImports(DraftImportStore store, DraftSaves saves, DraftReadStore reads, DraftSaveStore writes,
                 DraftExchange exchange, ObjectMapper json) {
        this.store = store;
        this.saves = saves;
        this.reads = reads;
        this.writes = writes;
        this.exchange = exchange;
        this.json = json;
    }

    /** 同一作者的批次修订和命令键在授权后查重，逻辑等价的 Markdown/JSON 共用原回执。 */
    public Receipt preview(DraftCaller caller, String workspace, String command, byte[] bytes) {
        commandKey(command);
        var input = exchange.parse(bytes);
        return saves.withWriter(caller, workspace, scope -> {
            var key = key(scope, input.key());
            var previous = store.byCommand(scope, command);
            if (previous == null) previous = store.batch(key);
            if (previous != null) {
                if (!hex(input.digest()).equals(previous.inputHex())) throw failure(ImportErrorCode.CONFLICT);
                return receipt(key, previous);
            }
            var catalog = catalog(scope);
            if (!input.payload().path("taxonomyVersion").asText().equals(catalog.path("version").asText())) {
                throw failure(ImportErrorCode.TAXONOMY);
            }
            var preview = previewDigest(hex(input.digest()), catalog);
            requireOne(store.create(new Upload(key, input.digest(), preview, command, "mysql:" + hex(digest(input.raw())),
                    input.payload().toString(), input.raw(), BatchState.PREVIEW.code)));
            previewItems(key, input, catalog);
            return receipt(key, require(key));
        });
    }

    /** 每次打开或导出都重新检查空间内当前作者权限。 */
    public Receipt read(DraftCaller caller, String workspace, String batchId, long revision) {
        var id = new BatchId(batchId, revision);
        return saves.withWriter(caller, workspace, scope -> {
            var key = key(scope, id);
            return receipt(key, require(key));
        });
    }

    /** 首次提交后锁定选集，未知结果的重发只能继续原选集。 */
    public Receipt commit(DraftCaller caller, String workspace, String batchId, long revision, String etag, String command, Commit request) {
        var id = new BatchId(batchId, revision);
        commandKey(command);
        var selected = selection(request);
        String plan = json.writeValueAsString(selected);
        byte[] fingerprint = digest(plan);
        saves.withWriter(caller, workspace, scope -> {
            var key = key(scope, id);
            var batch = require(key);
            if (!etag(batch).equals(etag)) throw failure(ImportErrorCode.CONFLICT);
            if (BatchState.PREVIEW.is(batch.status())) {
                var ready = store.items(key).stream().filter(entry -> State.READY.is(entry.state())).map(Entry::itemKey).toList();
                if (!ready.containsAll(selected)) throw failure(ImportErrorCode.SELECTION);
                // 以生成预览时实际使用的词表为准，兼容存量回执的原始文件声明。
                if (!batch.previewHex().equals(hex(previewDigest(batch.inputHex(), catalog(scope))))) {
                    throw failure(ImportErrorCode.CONFLICT);
                }
                requireOne(store.freeze(key, command, fingerprint, plan, BatchState.PREVIEW.code, BatchState.RUNNING.code));
            } else if (!hex(fingerprint).equals(batch.selectionHex())) {
                throw failure(ImportErrorCode.CONFLICT);
            }
            return Boolean.TRUE;
        });
        return resume(caller, workspace, batchId, revision);
    }

    /** 每次只处理一个已选未完成项，服务中断或授权变更后保留已提交事实。 */
    public Receipt resume(DraftCaller caller, String workspace, String batchId, long revision) {
        var id = new BatchId(batchId, revision);
        var work = saves.withWriter(caller, workspace, scope -> {
            var key = key(scope, id);
            var batch = require(key);
            if (BatchState.PREVIEW.is(batch.status())) throw failure(ImportErrorCode.CONFLICT);
            if (!BatchState.RUNNING.is(batch.status())) return new Work(batch, List.of());
            var selected = new HashSet<>(json.readTree(batch.plan()).valueStream().map(JsonNode::asText).toList());
            return new Work(batch, store.items(key).stream()
                    .filter(entry -> State.READY.is(entry.state()) && selected.contains(entry.itemKey()))
                    .map(Entry::position).toList());
        });
        if (BatchState.RUNNING.is(work.batch().status())) {
            var payload = json.readTree(work.batch().payload());
            for (int position : work.positions()) importItem(caller, workspace, id, payload, position);
        }
        return saves.withWriter(caller, workspace, scope -> {
            var key = key(scope, id);
            var batch = require(key);
            var items = store.items(key);
            if (BatchState.RUNNING.is(batch.status())) {
                var complete = items.stream().allMatch(entry -> State.IMPORTED.is(entry.state()) || State.DUPLICATE.is(entry.state()));
                requireOne(store.finish(key, BatchState.RUNNING.code, (complete ? BatchState.COMPLETED : BatchState.PARTIAL).code));
                batch = require(key);
            }
            return receipt(batch, items);
        });
    }

    private void previewItems(Key key, Input input, JsonNode catalog) {
        var seen = new HashSet<String>();
        int position = 0;
        for (var card : input.payload().path("cards")) {
            var pointer = "/cards/" + position;
            var itemKey = itemKey(card, pointer);
            var item = new Entry(position++, itemKey, State.READY.code, hex(digest(exchange.canonical(card))), null, pointer, null);
            var checked = seen.add(itemKey) ? validate(key.scope(), card, catalog, item)
                    : new Entry(item.position(), pointer, State.INVALID.code, item.digestHex(), Issue.DUPLICATE_INPUT.code, pointer, null);
            requireOne(store.add(key, checked));
        }
        for (int relation = 0; relation < input.payload().path("relations").size(); relation++) {
            var pointer = "/relations/" + relation;
            requireOne(store.add(key, new Entry(position++, pointer, State.BLOCKED.code, null, Issue.RELATION.code, pointer, null)));
        }
    }

    private void importItem(DraftCaller caller, String workspace, BatchId batch, JsonNode payload, int position) {
        saves.withWriter(caller, workspace, scope -> {
            var key = key(scope, batch);
            if (!BatchState.RUNNING.is(require(key).status())) return Boolean.FALSE;
            var item = store.item(key, position);
            if (item == null) throw failure(ImportErrorCode.UNAVAILABLE);
            if (!State.READY.is(item.state())) return Boolean.FALSE;
            var card = payload.path("cards").get(position);
            var checked = validate(scope, card, catalog(scope), item);
            if (State.READY.is(checked.state())) {
                var draft = stableDraftId(scope, item.itemKey());
                if (writes.exists(scope, draft)) {
                    checked = result(item, State.BLOCKED, Issue.VERSION);
                } else {
                    // 新草稿不带权威基准，因此只走本地保存并加入此事务。回执失败也将回滚草稿和审计。
                    saves.save(caller, workspace, draft, new DraftSaves.Command(0, null, exchange.draft(card)));
                    checked = item.withResult(State.IMPORTED.code, null, draft);
                }
            }
            requireOne(store.save(key, checked, State.READY.code, BatchState.RUNNING.code));
            return Boolean.TRUE;
        });
    }

    private Entry validate(DraftReadStore.Scope scope, JsonNode card, JsonNode catalog, Entry item) {
        var schemaPointer = exchange.schemaProblem(card, item.pointer());
        if (schemaPointer != null) return new Entry(item.position(), item.itemKey(), State.INVALID.code, item.digestHex(),
                Issue.SCHEMA.code, schemaPointer.length() <= MAX_POINTER ? schemaPointer : item.pointer(), null);
        var prior = store.prior(scope, item.itemKey());
        if (prior != null) {
            return item.digestHex().equals(prior.digestHex()) ? item.withResult(State.DUPLICATE.code, null, prior.draftId())
                    : result(item, State.BLOCKED, Issue.VERSION);
        }
        String id = card.path("id").asText();
        if (DraftExchange.authoredId(id) || store.existingKnowledge(scope, id)) {
            return issueAt(item, State.BLOCKED, Issue.EXISTING, "/id");
        }
        if (exchange.requiresGovernance(card)) return result(item, State.BLOCKED, Issue.GOVERNANCE);
        if (card.path("body").valueStream().anyMatch(field -> !field.isTextual())) {
            return issueAt(item, State.BLOCKED, Issue.STRUCTURED, "/body");
        }
        try {
            var draft = exchange.draft(card);
            if (!catalog.path("topics").path(draft.topic()).path("domains").has(draft.domain())) {
                return issueAt(item, State.INVALID, Issue.TERM, "/classification");
            }
        } catch (DraftContentRules.Invalid invalid) {
            return result(item, State.INVALID, Issue.EDITOR);
        }
        return item;
    }

    private JsonNode catalog(DraftReadStore.Scope scope) {
        var current = reads.classificationCatalog(scope);
        if (current == null) throw failure(ImportErrorCode.MISSING);
        return json.readTree(current);
    }

    private static byte[] previewDigest(String inputHex, JsonNode catalog) {
        return digest(inputHex + ":" + catalog.path("version").asText());
    }

    private static Set<String> selection(Commit request) {
        if (request == null || request.selected() == null || request.selected().isEmpty()
                || request.selected().size() > DraftExchange.MAX_ROWS
                || request.selected().stream().anyMatch(item -> item == null || item.length() > 394)) {
            throw failure(ImportErrorCode.SELECTION);
        }
        var keys = new TreeSet<>(request.selected());
        if (keys.size() != request.selected().size()) throw failure(ImportErrorCode.SELECTION);
        return keys;
    }

    private static String itemKey(JsonNode card, String fallback) {
        var id = card.path("id");
        var version = card.path("version");
        if (!id.isTextual() || id.asText().length() > 191 || !STABLE_ID.matcher(id.asText()).matches()
                || !version.isIntegralNumber() || !version.canConvertToLong()) {
            return fallback;
        }
        return id.asText() + "@" + version.asText();
    }

    private static String stableDraftId(DraftReadStore.Scope scope, String itemKey) {
        return UUID.nameUUIDFromBytes((scope.workspaceId() + ":" + scope.authorId() + ":" + itemKey)
                .getBytes(StandardCharsets.UTF_8)).toString();
    }

    private static Entry issueAt(Entry item, State state, Issue issue, String suffix) {
        return new Entry(item.position(), item.itemKey(), state.code, item.digestHex(), issue.code, item.pointer() + suffix, null);
    }

    private static Entry result(Entry item, State state, Issue issue) {
        return item.withResult(state.code, issue.code, null);
    }

    private static Key key(DraftReadStore.Scope scope, BatchId id) {
        return new Key(scope, id.batchId(), id.revision());
    }

    private Batch require(Key key) {
        var batch = store.batch(key);
        if (batch == null) throw failure(ImportErrorCode.MISSING);
        return batch;
    }

    private static void requireOne(int rows) {
        if (rows != 1) throw failure(ImportErrorCode.UNAVAILABLE);
    }

    private Receipt receipt(Key key, Batch batch) {
        return receipt(batch, store.items(key));
    }

    private static Receipt receipt(Batch batch, List<Entry> entries) {
        return new Receipt(batch.batchId(), batch.revision(), batch.status(), etag(batch),
                entries.stream().map(entry -> new Item(entry.itemKey(), entry.state(), entry.code(), entry.pointer(), entry.draftId())).toList());
    }

    private static String etag(Batch batch) {
        return "\"" + batch.previewHex() + "\"";
    }

    /** 选集、条目及安全结果使用已建立的前端代码。 */
    public record Commit(List<String> selected) {}
    public record Item(String itemKey, String state, String code, String pointer, String draftId) {}
    public record Receipt(String batchId, long revision, String state, String previewEtag, List<Item> items) {}

    private record Work(Batch batch, List<Integer> positions) {}

    private enum BatchState {
        PREVIEW("PREVIEW_READY"), RUNNING("RUNNING"), PARTIAL("PARTIAL"), COMPLETED("COMPLETED");
        private final String code;
        BatchState(String code) { this.code = code; }
        boolean is(String value) { return code.equals(value); }
    }

    private enum State {
        READY("READY"), INVALID("INVALID"), DUPLICATE("DUPLICATE"), IMPORTED("IMPORTED"), BLOCKED("BLOCKED");
        private final String code;
        State(String code) { this.code = code; }
        boolean is(String value) { return code.equals(value); }
    }

    private enum Issue {
        DUPLICATE_INPUT("DUPLICATE_INPUT_ITEM"), SCHEMA("SCHEMA_INVALID"), VERSION("VERSION_CONFLICT"), RELATION("RELATION_REVIEW_REQUIRED"),
        EXISTING("EXISTING_KNOWLEDGE_REVIEW_REQUIRED"), GOVERNANCE("GOVERNANCE_REVIEW_REQUIRED"),
        STRUCTURED("STRUCTURED_FIELD_REVIEW_REQUIRED"), TERM("TAXONOMY_TERM_MISSING"), EDITOR("EDITOR_FIELD_INVALID");
        private final String code;
        Issue(String code) { this.code = code; }
    }
}
