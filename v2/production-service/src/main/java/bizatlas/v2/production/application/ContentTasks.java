package bizatlas.v2.production.application;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

import bizatlas.contract.error.BusinessException;
import bizatlas.draft.DraftContent;
import bizatlas.draft.DraftContent.Block;
import bizatlas.draft.DraftContent.BlockKind;
import bizatlas.draft.DraftContentRules;
import bizatlas.v2.production.application.ContentTaskAssistantSource.Origin;
import bizatlas.v2.production.application.ContentTaskAssistantSource.Pointer;
import bizatlas.v2.production.application.ContentTaskAssistantSource.Proof;
import bizatlas.v2.production.application.ContentTaskStore.NewTask;
import bizatlas.v2.production.application.ContentTaskStore.Row;
import bizatlas.v2.production.application.ContentTaskStore.TaskScope;
import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** 作者任务、工作稿移交和探索发行验收的实际用例，状态变更与命令回执原子写入。 */
@Service
@ConditionalOnProperty(name = "bizatlas.production.draft-write-enabled", havingValue = "true")
public class ContentTasks {
    private static final int MAX_BATCH = 8;
    private static final int MAX_TITLE = 240;
    private static final int MAX_NOTE = 2000;
    private static final int MAX_MATERIAL = 5000;
    private static final int MAX_FINDING = 25;
    private static final int MAX_KEY = 191;
    private static final long MAX_EXACT = 0xffff_ffffL;
    private static final Pattern KNOWLEDGE_ID = Pattern.compile("[a-z][a-z0-9-]*(\\.[a-z][a-z0-9-]*)+");
    private static final Pattern MODULE = Pattern.compile("module\\.[a-z][a-z0-9-]*(?:\\.[a-z][a-z0-9-]*)+");
    private static final String AUDIT_PREFIX = "content-task:";
    private static final String BATCH_PREFIX = "content-task-batch:";
    private static final String MODEL_PROVIDER = "deepseek";
    private static final String UNVERIFIED_KIND = "TO_VERIFY";
    private static final String UNVERIFIED_LEVEL = "E0";
    private final DraftSaves drafts;
    private final DraftReads visibleDrafts;
    private final DraftReadStore reading;
    private final ContentTaskStore store;
    private final ContentTaskEvidence evidence;
    private final DraftCandidateGenerator generator;
    private final ContentTaskAssistantSource assistantSources;
    private final ObjectMapper json;

    ContentTasks(DraftSaves drafts, DraftReads visibleDrafts, DraftReadStore reading, ContentTaskStore store,
                 ContentTaskEvidence evidence, DraftCandidateGenerator generator, ContentTaskAssistantSource assistantSources,
                 ObjectMapper json) {
        this.drafts = drafts;
        this.visibleDrafts = visibleDrafts;
        this.reading = reading;
        this.store = store;
        this.evidence = evidence;
        this.generator = generator;
        this.assistantSources = assistantSources;
        this.json = json;
    }

    /** 日常任务列表只投影作者本人，避免为未展开的交付记录读取权威内容。 */
    public List<Summary> list(DraftCaller caller, String workspace) {
        return drafts.withTaskWriter(caller, workspace, scope -> store.latest(scope).stream().map(this::summary).toList());
    }

    /** 工作台只展示当前职责授权的分类，单独读取分类不会扩大草稿访问权限。 */
    public TaskCatalog catalog(DraftCaller caller, String workspace) {
        return drafts.withTaskWriter(caller, workspace, scope -> {
            String payload = reading.classificationCatalog(scope.identity());
            var topics = payload == null ? List.<TaskTopic>of() : json.readTree(payload).path("topics").properties().stream()
                    .map(topic -> new TaskTopic(topic.getKey(), topic.getValue().path("title").asText(),
                            topic.getValue().path("domains").properties().stream()
                                    .filter(domain -> scope.allows(domain.getKey()))
                                    .map(domain -> new TaskDomain(domain.getKey(), domain.getValue().path("title").asText()))
                                    .toList()))
                    .filter(topic -> !topic.domains().isEmpty()).toList();
            return new TaskCatalog(scope.workspaceKey(), scope.allDomains(), topics);
        });
    }

    /** 打开任务时重新查询已登记的发行引用，撤回或失权会隐藏具体链接。 */
    public Detail detail(DraftCaller caller, String workspace, long id) {
        var current = drafts.withTaskWriter(caller, workspace, scope -> snapshot(scope, id));
        var receipt = current.delivery();
        boolean visible = receipt != null && current.referenceScope()
                && evidence.verify(caller, receipt, current.summary().target()) == ContentTaskEvidence.Decision.VERIFIED;
        if (receipt != null) {
            // 两个服务使用各自事务。权威调用结束后重新确认本地任务和责任人仍为同一版本。
            drafts.withTaskWriter(caller, workspace, scope -> {
                if (require(scope, id).revision() != current.summary().revision()) throw fail(ContentTaskErrorCode.CONFLICT);
                return Boolean.TRUE;
            });
        }
        return new Detail(current.summary(), visible ? receipt : null, current.history(), current.generation(),
                generator.enabled() && caller.externalDraftAuthorized(),
                current.assistantSource() == null ? null : current.assistantSource().pointer());
    }

    /** 同命令、同内容返回原任务，不重复登记。 */
    public Detail create(DraftCaller caller, String workspace, String command, Input input) {
        String key = uuid(command);
        var normalized = checked(input);
        byte[] hash = digest(normalized);
        if (normalized.source() != null) return createFromAssistant(caller, workspace, key, hash, normalized);
        long id = drafts.withTaskWriter(caller, workspace, scope -> {
            requireDomain(scope, null);
            var previous = previous(scope, Action.CREATE, key, hash);
            if (previous != null) return Long.parseLong(previous.result());
            var row = insert(scope, normalized, null, null, null);
            audit(scope, Action.CREATE, key, hash, target(row.id()), String.valueOf(row.id()), row);
            return row.id();
        });
        return detail(caller, workspace, id);
    }

    /** 预览由原会话当前可读回执返回，客户端提供的标题、发行和缺口正文不作为来源。 */
    public SourcePreview assistantSource(DraftCaller caller, String workspace, Pointer requested) {
        var pointer = checkedSource(requested);
        var fence = drafts.withTaskWriter(caller, workspace, this::referenceFence);
        var proof = assistantSources.verify(caller, pointer);
        drafts.withTaskWriter(caller, workspace, scope -> {
            verifyFence(fence, scope);
            return Boolean.TRUE;
        });
        return new SourcePreview(proof.origin().kind(), proof.origin().format(), proof.origin().sequence(), proof.text());
    }

    private Detail createFromAssistant(DraftCaller caller, String workspace, String key, byte[] hash, Input input) {
        var prepared = drafts.withTaskWriter(caller, workspace, scope -> {
            var fence = referenceFence(scope);
            var previous = previous(scope, Action.CREATE, key, hash);
            return new SourceCreation(fence, previous == null ? null : Long.valueOf(previous.result()));
        });
        if (prepared.priorId() != null) return detail(caller, workspace, prepared.priorId());
        var proof = assistantSources.verify(caller, input.source());
        long id = drafts.withTaskWriter(caller, workspace, scope -> {
            verifyFence(prepared.fence(), scope);
            requireDomain(scope, null);
            var previous = previous(scope, Action.CREATE, key, hash);
            if (previous != null) return Long.parseLong(previous.result());
            var row = insert(scope, input, null, null, proof.origin());
            audit(scope, Action.CREATE, key, hash, target(row.id()), String.valueOf(row.id()), row);
            return row.id();
        });
        return detail(caller, workspace, id);
    }

    /** 整批登记与审计同一事务，已提交的批次可从原命令键打开。 */
    public List<Summary> createBatch(DraftCaller caller, String workspace, String command, Batch input) {
        String key = uuid(command);
        var items = checkedBatch(input);
        byte[] hash = digest(items);
        return drafts.withTaskWriter(caller, workspace, scope -> {
            items.forEach(item -> requireDomain(scope, item.target()));
            var previous = previous(scope, Action.BATCH, key, hash);
            if (previous != null) return requireBatch(scope, key);
            var legacy = store.batch(scope, key);
            if (!legacy.isEmpty()) {
                var original = legacy.stream().map(this::summary)
                        .map(row -> new Specification(new Input(row.kind(), row.title(), row.note()), row.target())).toList();
                if (!original.equals(items)) throw fail(ContentTaskErrorCode.CONFLICT);
                requireOne(store.audit(scope, Action.BATCH.code, key, hash, BATCH_PREFIX + key, key, "{}"));
                return legacy.stream().map(this::summary).toList();
            }
            for (var specification : items) classification(scope, specification.target());
            for (var specification : items) {
                var row = insert(scope, specification.input(), key, specification.target(), null);
                audit(scope, Action.CREATE, null, null, target(row.id()), String.valueOf(row.id()), row);
            }
            requireOne(store.audit(scope, Action.BATCH.code, key, hash, BATCH_PREFIX + key, key, "{}"));
            return requireBatch(scope, key);
        });
    }

    /** 从已登记的批次恢复，不试图重新创建或处理已经保存的子任务。 */
    public List<Summary> batch(DraftCaller caller, String workspace, String batch) {
        String key = uuid(batch);
        return drafts.withTaskWriter(caller, workspace, scope -> requireBatch(scope, key));
    }

    /** 工作中允许修改标题及说明，保留原批次、目标和既有关联。 */
    public Detail edit(DraftCaller caller, String workspace, long id, String command, Edit input) {
        var fields = checked(new Input(Kind.GAP.code, input.title(), input.note()));
        return mutate(caller, workspace, id, uuid(command), Action.EDIT, input.revision(), digest(List.of(id, input.revision(), fields)),
                row -> {
                    editable(row);
                    var data = object(row.input());
                    data.put("title", fields.title()).put("note", fields.note());
                    return changed(row, fields.title(), row.status(), data.toString(), row.result());
                });
    }

    /** 当前责任人从待办进入处理，状态同一次修订围栏更新。 */
    public Detail start(DraftCaller caller, String workspace, long id, String command, Revision input) {
        return mutate(caller, workspace, id, uuid(command), Action.START, input.revision(), digest(List.of(id, input)),
                row -> {
                    if (!State.OPEN.is(row.status())) throw fail(ContentTaskErrorCode.CONFLICT);
                    return changed(row, row.title(), State.RUNNING.code, row.input(), row.result());
                });
    }

    /** 固定作者拥有的当前工作稿修订，任务与工作稿各自保留用途和独立审核流程。 */
    public Detail attach(DraftCaller caller, String workspace, long id, String command, Attach input) {
        String key = uuid(command);
        String draftId = uuid(input.draftId());
        if (input.draftRevision() < 1) throw fail(ContentTaskErrorCode.INVALID);
        byte[] hash = digest(List.of(id, input));
        if (!prepare(caller, workspace, id, key, Action.ATTACH, input.revision(), hash).replay()) {
            var visible = DraftSaves.requireReadable(visibleDrafts.detail(caller, workspace, draftId));
            if (visible.draft().revision() != input.draftRevision()) throw fail(ContentTaskErrorCode.CONFLICT);
            drafts.withWriter(caller, workspace, draftScope -> {
                var scope = TaskScope.full(draftScope);
                write(scope, id, key, Action.ATTACH, input.revision(), hash, row -> {
                    editable(row);
                    var draft = reading.draft(scope.identity(), draftId);
                    if (draft == null || draft.revision() != input.draftRevision()) throw fail(ContentTaskErrorCode.CONFLICT);
                    var target = readTarget(object(row.input()));
                    if (target != null) draftTarget(target, draft);
                    var result = object(row.result()).put("draftId", draftId).put("draftRevision", input.draftRevision());
                    return changed(row, row.title(), State.RUNNING.code, row.input(), result.toString());
                });
                return Boolean.TRUE;
            });
        }
        return detail(caller, workspace, id);
    }

    /** 仅将作者确认的本次材料及标题交给助手。等待外部生成时释放本地事务。 */
    public Detail generate(DraftCaller caller, String workspace, long id, String command, Generate input) {
        String key = uuid(command);
        var target = new Target(input.type(), input.topic(), input.domain());
        var fields = generationFields(input, target);
        byte[] hash = digest(List.of(id, input));
        var ready = drafts.withWriter(caller, workspace, draftScope -> {
            var scope = TaskScope.full(draftScope);
            var row = require(scope, id);
            if (previous(scope, Action.GENERATE, key, hash) != null) return GenerationWork.replayed();
            if (!caller.externalDraftAuthorized()) throw fail(ContentTaskErrorCode.FORBIDDEN);
            if (!Boolean.TRUE.equals(input.externalMaterialAllowed())) throw fail(ContentTaskErrorCode.MATERIAL_PERMISSION);
            if (!generator.enabled()) throw fail(ContentTaskErrorCode.MODEL_DISABLED);
            matching(row, input.revision());
            generationTarget(scope, row, target);
            var source = storedSource(object(row.input()));
            var fence = source == null ? scopeFence(scope) : referenceFence(scope);
            return new GenerationWork(fence, row.title(), source);
        });
        if (ready.fence() == null) return detail(caller, workspace, id);
        var original = sourceProof(caller, ready.source());
        // 已关联的会话仍按原权限核验。只有作者本次明确输入并授权的材料进入外部载荷。
        var candidate = generator.generate(caller,
                new DraftCandidateGenerator.Request(ready.title(), input.type(), input.material(), fields, true));
        var content = checkedCandidate(ready.title(), target, candidate);
        if (original != null && !original.equals(sourceProof(caller, ready.source()))) throw fail(ContentTaskErrorCode.SOURCE_CHANGED);
        drafts.withWriter(caller, workspace, draftScope -> {
            var scope = TaskScope.full(draftScope);
            verifyFence(ready.fence(), scope);
            write(scope, id, key, Action.GENERATE, input.revision(), hash, row -> {
                generationTarget(scope, row, target);
                String draft = UUID.randomUUID().toString();
                var saved = drafts.save(caller, workspace, draft, new DraftSaves.Command(0, null, content));
                var provenance = new Generation(MODEL_PROVIDER, candidate.model(), candidate.digest(), UNVERIFIED_KIND, UNVERIFIED_LEVEL, draft);
                var result = object(row.result()).put("draftId", draft).put("draftRevision", saved.draft().revision());
                result.set("generation", json.valueToTree(provenance));
                var stored = object(row.input());
                if (original != null) stored.set("assistantSource", json.valueToTree(original.origin()));
                return changed(row, row.title(), State.RUNNING.code, stored.toString(), result.toString());
            });
            return Boolean.TRUE;
        });
        return detail(caller, workspace, id);
    }

    private ScopeFence referenceFence(TaskScope scope) {
        requireDomain(scope, null);
        if (!DraftBaseLookup.REFERENCE_WORKSPACE.equals(scope.workspaceKey())) throw fail(ContentTaskErrorCode.FORBIDDEN);
        return scopeFence(scope);
    }

    private ScopeFence scopeFence(TaskScope scope) {
        return new ScopeFence(scope.workspaceId(), scope.authorId(), reading.snapshotEpoch());
    }

    private void verifyFence(ScopeFence fence, TaskScope scope) {
        if (scope.workspaceId() != fence.workspaceId() || scope.authorId() != fence.authorId()) {
            throw fail(ContentTaskErrorCode.FORBIDDEN);
        }
        if (reading.snapshotEpoch() != fence.epoch()) throw fail(ContentTaskErrorCode.CONFLICT);
    }

    private Proof sourceProof(DraftCaller caller, SourceBinding binding) {
        if (binding == null) return null;
        var proof = assistantSources.verify(caller, binding.pointer());
        if (binding.origin() != null && !binding.origin().equals(proof.origin())) throw fail(ContentTaskErrorCode.SOURCE_CHANGED);
        return proof;
    }

    private List<String> generationFields(Generate input, Target target) {
        if (!Boolean.TRUE.equals(input.materialAllowed())) throw fail(ContentTaskErrorCode.MATERIAL_PERMISSION);
        if (!present(input.material(), MAX_MATERIAL) || input.material().length() > MAX_MATERIAL
                || !present(target.topic(), MAX_KEY) || !present(target.domain(), MAX_KEY)) {
            throw fail(ContentTaskErrorCode.INVALID);
        }
        try {
            return DraftContentRules.expectedFields(target.type());
        } catch (DraftContentRules.Invalid invalid) {
            throw fail(ContentTaskErrorCode.INVALID);
        }
    }

    private void generationTarget(TaskScope scope, Row task, Target target) {
        editable(task);
        var original = readTarget(object(task.input()));
        if (original != null && !original.equals(target)) throw fail(ContentTaskErrorCode.CLASSIFICATION);
        if (object(task.result()).path("draftId").isTextual()) throw fail(ContentTaskErrorCode.CONFLICT);
        classification(scope, target);
    }

    private static DraftContent checkedCandidate(String title, Target target, DraftCandidateGenerator.Candidate candidate) {
        // 待核说明写入既有正文块，作者打开编辑器和审核冻结正文时均可见。
        var notice = new Block(BlockKind.TEXT, "AI 起草 · E0 待核", List.of("陈述级别"),
                List.of(List.of("TO_VERIFY · 本草稿中的模型陈述均待人工核对，核对前不作正式依据。")));
        try {
            var content = DraftContentRules.checked(new DraftContent(title, candidate.summary(), candidate.scope(), target.type(),
                    target.topic(), target.domain(), candidate.fields(), List.of(notice)));
            DraftContentRules.requireComplete(content);
            return content;
        } catch (DraftContentRules.Invalid invalid) {
            throw fail(ContentTaskErrorCode.MODEL_OUTPUT);
        }
    }

    /** 登记探索发行的正式验收回执。权威核验在本地事务之外进行，写回再次检查任务修订。 */
    public Detail complete(DraftCaller caller, String workspace, long id, String command, Complete input) {
        String key = uuid(command);
        var delivery = checkedDelivery(input.release(), input.module(), input.card(), input.version());
        byte[] hash = digest(List.of(id, input));
        var prepared = prepare(caller, workspace, id, key, Action.COMPLETE, input.revision(), hash);
        if (prepared.replay()) return detail(caller, workspace, id);
        if (!prepared.referenceScope()) throw fail(ContentTaskErrorCode.MISSING);
        var previous = readDelivery(prepared.row());
        if (previous != null && !previous.equals(delivery)) throw fail(ContentTaskErrorCode.CONFLICT);
        requireVerified(evidence.verify(caller, delivery, readTarget(object(prepared.row().input()))));
        if (previous != null) return detail(caller, workspace, id);
        return mutate(caller, workspace, id, key, Action.COMPLETE, input.revision(), hash, row -> {
            if (State.CANCELLED.is(row.status()) || State.FAILED.is(row.status())) throw fail(ContentTaskErrorCode.CONFLICT);
            var result = object(row.result());
            result.set("delivery", json.valueToTree(delivery));
            return changed(row, row.title(), State.DONE.code, row.input(), result.toString());
        });
    }

    private Preparation prepare(DraftCaller caller, String workspace, long id, String command, Action action, long revision, byte[] hash) {
        return drafts.withTaskWriter(caller, workspace, scope -> {
            var row = require(scope, id);
            boolean replay = previous(scope, action, command, hash) != null;
            if (!replay) matching(row, revision);
            return new Preparation(row, replay, DraftBaseLookup.REFERENCE_WORKSPACE.equals(scope.workspaceKey()));
        });
    }

    private Detail mutate(DraftCaller caller, String workspace, long id, String command, Action action, long expected, byte[] hash,
                          UnaryOperator<Row> update) {
        drafts.withTaskWriter(caller, workspace, scope -> {
            write(scope, id, command, action, expected, hash, update);
            return Boolean.TRUE;
        });
        return detail(caller, workspace, id);
    }

    private void write(TaskScope scope, long id, String command, Action action, long expected, byte[] hash, UnaryOperator<Row> update) {
        var row = require(scope, id);
        if (previous(scope, action, command, hash) != null) return;
        matching(row, expected);
        var next = update.apply(row);
        if (store.change(scope, next, expected) != 1) throw fail(ContentTaskErrorCode.CONFLICT);
        audit(scope, action, command, hash, target(id), String.valueOf(id), next);
    }

    private ContentTaskStore.CommandReceipt previous(TaskScope scope, Action action, String command, byte[] hash) {
        var saved = store.command(scope, action.code, command);
        if (saved != null && !saved.digest().equals(DraftExchange.hex(hash))) throw fail(ContentTaskErrorCode.CONFLICT);
        return saved;
    }

    private void audit(TaskScope scope, Action action, String command, byte[] hash, String target, String result, Row row) {
        String details = json.createObjectNode().put("revision", row.revision()).put("status", row.status()).toString();
        requireOne(store.audit(scope, action.code, command, hash, target, result, details));
    }

    private Row insert(TaskScope scope, Input input, String batch, Target target, Origin assistantSource) {
        requireDomain(scope, target);
        var data = json.valueToTree(input);
        var payload = (ObjectNode) data;
        if (batch != null) payload.put("batch", batch);
        if (target != null) payload.set("target", json.valueToTree(target));
        payload.remove("source");
        if (assistantSource != null) payload.set("assistantSource", json.valueToTree(assistantSource));
        var task = new NewTask(scope, input.kind(), input.title(), payload.toString());
        requireOne(store.create(task));
        return require(scope, task.id());
    }

    private List<Summary> requireBatch(TaskScope scope, String key) {
        var items = store.batch(scope, key);
        if (items.isEmpty()) throw fail(ContentTaskErrorCode.MISSING);
        return items.stream().map(this::summary).toList();
    }

    private Snapshot snapshot(TaskScope scope, long id) {
        var row = require(scope, id);
        var metadata = object(row.result()).path("generation");
        var generation = metadata.isObject() ? json.treeToValue(metadata, Generation.class) : null;
        return new Snapshot(summary(row), readDelivery(row), DraftBaseLookup.REFERENCE_WORKSPACE.equals(scope.workspaceKey()), generation,
                storedSource(object(row.input())),
                store.history(scope, target(id)).stream().map(item -> {
                    var detail = object(item.details());
                    return new History(item.id(), item.action(), detail.path("revision").asLong(), detail.path("status").asText(), item.occurredAt());
                }).toList());
    }

    private Row require(TaskScope scope, long id) {
        var row = store.task(scope, id);
        if (row == null) throw fail(ContentTaskErrorCode.MISSING);
        return row;
    }

    private Summary summary(Row row) {
        var input = object(row.input());
        var result = object(row.result());
        String draftId = result.path("draftId").asText(null);
        Long draftRevision = result.path("draftRevision").isIntegralNumber() ? result.path("draftRevision").asLong() : null;
        return new Summary(row.id(), row.kind(), row.title(), row.status(), row.revision(), input.path("note").asText(""),
                input.path("batch").asText(null), readTarget(input), draftId, draftRevision, result.path("delivery").isObject());
    }

    private static Target readTarget(ObjectNode input) {
        var target = input.path("target");
        return target.isObject() ? new Target(target.path("type").asText(), target.path("topic").asText(), target.path("domain").asText()) : null;
    }

    private SourceBinding storedSource(ObjectNode input) {
        var source = input.path("assistantSource");
        if (source.isObject()) {
            var original = json.treeToValue(source, Origin.class);
            return new SourceBinding(checkedSource(original.pointer()), original);
        }
        // 旧任务只保存了源回合指针，首次重新授权并成功生成时回填确切证据。
        if (input.path("session").isTextual()) {
            return new SourceBinding(checkedSource(new Pointer(input.path("session").asText(), input.path("turn").asText(),
                    input.path("finding").asInt(-1))), null);
        }
        return null;
    }

    private Delivery readDelivery(Row row) {
        var value = object(row.result()).path("delivery");
        if (!value.isObject()) return null;
        var ref = value.path("ref");
        return checkedDelivery(value.path("release").asLong(), value.path("module").asText(), ref.path("id").asText(), ref.path("version").asLong());
    }

    private ObjectNode object(String content) {
        if (content == null) return json.createObjectNode();
        JsonNode input = json.readTree(content);
        if (input instanceof ObjectNode result) return result;
        throw fail(ContentTaskErrorCode.UNAVAILABLE);
    }

    private void draftTarget(Target expected, DraftReadStore.Draft draft) {
        var body = object(draft.payload());
        if (!expected.type().equals(draft.type()) || !expected.topic().equals(body.path("topic").asText())
                || !expected.domain().equals(body.path("domain").asText())) {
            throw fail(ContentTaskErrorCode.CLASSIFICATION);
        }
    }

    private static void requireDomain(TaskScope scope, Target target) {
        if (!scope.allows(target == null ? null : target.domain())) throw fail(ContentTaskErrorCode.FORBIDDEN);
    }

    private void classification(TaskScope scope, Target target) {
        String payload = reading.classificationCatalog(scope.identity());
        if (payload == null || !json.readTree(payload).path("topics").path(target.topic()).path("domains").has(target.domain())) {
            throw fail(ContentTaskErrorCode.CLASSIFICATION);
        }
    }

    private List<Specification> checkedBatch(Batch input) {
        if (input == null || input.items() == null || input.items().size() < 2 || input.items().size() > MAX_BATCH
                || !present(input.topic(), MAX_KEY) || !present(input.domain(), MAX_KEY)) throw fail(ContentTaskErrorCode.INVALID);
        var titles = new HashSet<String>();
        var items = new ArrayList<Specification>();
        for (var item : input.items()) {
            if (item == null || item.type() == null) throw fail(ContentTaskErrorCode.INVALID);
            var fields = checked(new Input(input.kind(), item.title(), input.note()));
            if (!titles.add(fields.title().toLowerCase(Locale.ROOT))) throw fail(ContentTaskErrorCode.INVALID);
            try {
                DraftContentRules.expectedFields(item.type());
            } catch (DraftContentRules.Invalid invalid) {
                throw fail(ContentTaskErrorCode.INVALID);
            }
            items.add(new Specification(fields, new Target(item.type(), input.topic(), input.domain())));
        }
        return items;
    }

    private static Input checked(Input input) {
        if (input == null || !Kind.valid(input.kind()) || !present(input.title(), MAX_TITLE)
                || input.note() != null && input.note().length() > MAX_NOTE) throw fail(ContentTaskErrorCode.INVALID);
        if (input.source() != null && !Kind.GAP.code.equals(input.kind())) throw fail(ContentTaskErrorCode.INVALID);
        return new Input(input.kind(), input.title().strip(), Objects.requireNonNullElse(input.note(), ""),
                input.source() == null ? null : checkedSource(input.source()));
    }

    private static Pointer checkedSource(Pointer pointer) {
        if (pointer == null || pointer.finding() < 0 || pointer.finding() >= MAX_FINDING) throw fail(ContentTaskErrorCode.INVALID);
        return new Pointer(uuid(pointer.session()), uuid(pointer.turn()), pointer.finding());
    }

    private static Delivery checkedDelivery(long release, String module, String card, long version) {
        if (release < 1 || release > MAX_EXACT || version < 1 || version > MAX_EXACT || !present(module, MAX_KEY)
                || !MODULE.matcher(module).matches() || !present(card, MAX_KEY) || !KNOWLEDGE_ID.matcher(card).matches()) {
            throw fail(ContentTaskErrorCode.INVALID);
        }
        return new Delivery(release, module, new Reference(card, version));
    }

    private static void requireVerified(ContentTaskEvidence.Decision decision) {
        switch (decision) {
            case VERIFIED -> { }
            case FORBIDDEN -> throw fail(ContentTaskErrorCode.FORBIDDEN);
            case MISSING -> throw fail(ContentTaskErrorCode.MISSING);
            case CLASSIFICATION -> throw fail(ContentTaskErrorCode.CLASSIFICATION);
            case UNAVAILABLE -> throw fail(ContentTaskErrorCode.UNAVAILABLE);
        }
    }

    private byte[] digest(Object value) { return DraftExchange.digest(json.writeValueAsString(value)); }
    private static String target(long id) { return AUDIT_PREFIX + id; }
    private static boolean present(String value, int limit) { return value != null && !value.isBlank() && value.strip().length() <= limit; }
    private static void requireOne(int count) { if (count != 1) throw fail(ContentTaskErrorCode.UNAVAILABLE); }
    private static void matching(Row row, long expected) { if (row.revision() != expected) throw fail(ContentTaskErrorCode.CONFLICT); }

    private static void editable(Row row) {
        if (!State.OPEN.is(row.status()) && !State.RUNNING.is(row.status())) throw fail(ContentTaskErrorCode.CONFLICT);
    }

    private static Row changed(Row row, String title, String status, String input, String result) {
        return new Row(row.id(), row.kind(), title, status, input, result, row.revision() + 1);
    }

    private static String uuid(String key) {
        try {
            if (key != null && UUID.fromString(key).toString().equals(key)) return key;
        } catch (IllegalArgumentException invalid) {
            throw fail(ContentTaskErrorCode.INVALID);
        }
        throw fail(ContentTaskErrorCode.INVALID);
    }

    private static BusinessException fail(ContentTaskErrorCode error) { return new BusinessException(error); }

    public record Input(String kind, String title, String note, @JsonInclude(JsonInclude.Include.NON_NULL) Pointer source) {
        Input(String kind, String title, String note) { this(kind, title, note, null); }
    }
    public record Edit(long revision, String title, String note) {}
    public record Revision(long revision) {}
    public record Attach(long revision, String draftId, long draftRevision) {}
    public record Generate(long revision, String type, String topic, String domain, String material, Boolean materialAllowed,
                           @JsonInclude(JsonInclude.Include.NON_NULL) Boolean externalMaterialAllowed) {}
    public record Complete(long revision, long release, String module, String card, long version) {}
    public record Target(String type, String topic, String domain) {}
    public record TaskCatalog(String workspace, boolean allDomains, List<TaskTopic> topics) {}
    public record TaskTopic(String key, String title, List<TaskDomain> domains) {}
    public record TaskDomain(String code, String title) {}
    public record Batch(String kind, String note, String topic, String domain, List<Item> items) {}
    public record Item(String title, String type) {}
    public record Reference(String id, long version) {}
    public record Delivery(long release, String module, Reference ref) {}
    public record Summary(long id, String kind, String title, String status, long revision, String note, String batch,
                          Target target, String draftId, Long draftRevision, boolean deliveryRecorded) {}
    public record History(long id, String action, long revision, String status, String occurredAt) {}
    public record Generation(String provider, String model, String digest, String claimKind, String evidenceLevel, String draftId) {}
    public record Detail(Summary task, Delivery delivery, List<History> history, Generation generation, boolean localDraftEnabled,
                         Pointer assistantSource) {}
    public record SourcePreview(String kind, String format, long sequence, String text) {}
    private record Specification(Input input, Target target) {}
    private record Preparation(Row row, boolean replay, boolean referenceScope) {}
    private record Snapshot(Summary summary, Delivery delivery, boolean referenceScope, Generation generation,
                            SourceBinding assistantSource, List<History> history) {}
    private record GenerationWork(ScopeFence fence, String title, SourceBinding source) {
        static GenerationWork replayed() { return new GenerationWork(null, null, null); }
    }
    private record ScopeFence(long workspaceId, long authorId, long epoch) {}
    private record SourceBinding(Pointer pointer, Origin origin) {}
    private record SourceCreation(ScopeFence fence, Long priorId) {}

    private enum Kind {
        GAP("GAP"), QUALITY("QUALITY");
        private final String code;
        Kind(String code) { this.code = code; }
        static boolean valid(String value) { return GAP.code.equals(value) || QUALITY.code.equals(value); }
    }

    private enum State {
        OPEN("OPEN"), RUNNING("RUNNING"), DONE("DONE"), CANCELLED("CANCELLED"), FAILED("FAILED");
        private final String code;
        State(String code) { this.code = code; }
        boolean is(String value) { return code.equals(value); }
    }

    private enum Action {
        CREATE("PRODUCTION_TASK_CREATE"), BATCH("PRODUCTION_TASK_BATCH"), EDIT("PRODUCTION_TASK_EDIT"),
        START("PRODUCTION_TASK_START"), ATTACH("PRODUCTION_TASK_ATTACH"), COMPLETE("PRODUCTION_TASK_COMPLETE"),
        GENERATE("PRODUCTION_TASK_GENERATE");
        private final String code;
        Action(String code) { this.code = code; }
    }
}
