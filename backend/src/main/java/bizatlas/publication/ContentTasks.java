package bizatlas.publication;

import java.util.*;
import java.util.regex.Pattern;

import com.fasterxml.jackson.annotation.JsonValue;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import bizatlas.assistant.AssistantHistory;
import bizatlas.assistant.AssistantModel;
import bizatlas.common.ApiError;
import bizatlas.draft.DraftContent;
import bizatlas.identity.PolicyFence;
import bizatlas.knowledge.AtlasRead;

import static bizatlas.common.JsonFields.strings;
import static bizatlas.common.JsonFields.textField;
import static bizatlas.common.RequestIds.isUuid;
import static bizatlas.common.Rows.number;
import static bizatlas.common.Rows.row;

/** 将缺口或复核事项交给实际编辑者。模型只起草，快照审批仍走编辑流程。 */
@Service
class ContentTasks {
    enum Kind {
        GAP("GAP"), QUALITY("QUALITY");
        private final String code;
        Kind(String code) { this.code = code; }
        @JsonValue String code() { return code; }
    }

    private enum Status {
        OPEN("OPEN"), DONE("DONE");
        final String code;
        Status(String code) { this.code = code; }
    }
    private static final int MAX_BATCH_SIZE = 8;
    private static final Pattern MODULE_ID = Pattern.compile("module\\.[a-z][a-z0-9-]*(?:\\.[a-z][a-z0-9-]*)+");

    record Input(Kind kind, String title, String note, String session, String turn, Integer finding) {}
    record Target(String type, String topic, String domain) {}
    record Item(String title, String type) {}
    record Batch(Kind kind, String note, String topic, String domain, List<Item> items) {}
    private record Stored(Kind kind, String title, String note, String session, String turn, Integer finding, String batch, Target target) {
        Input input() { return new Input(kind, title, note, session, turn, finding); }
    }
    record Generate(String type, String topic, String domain, String material, Boolean allowExternal) {}
    record Complete(Long release, String module, String card, Long version) {}
    record Receipt(long release, String module, AtlasRead.Ref ref) {}
    record Task(long id, String title, String kind, String status, String note, String draftId, String batch, Target target,
                Receipt delivery) {}
    private record Work(long epoch, long space, long actor, ContentTaskMapper.TaskRow task) {}

    private final ContentTaskMapper tasks;
    private final DraftEditor editor;
    private final AssistantHistory history;
    private final AssistantModel model;
    private final AtlasRead read;
    private final PolicyFence policy;
    private final ObjectMapper json;

    ContentTasks(ContentTaskMapper tasks, DraftEditor editor, AssistantHistory history, AssistantModel model,
                 AtlasRead read, PolicyFence policy, ObjectMapper json) {
        this.tasks = tasks;
        this.editor = editor;
        this.history = history;
        this.model = model;
        this.read = read;
        this.policy = policy;
        this.json = json;
    }

    List<Task> list(String login, String workspace) {
        return policy.protect(epoch -> tasks.tasks(editor.admin(login, workspace).id(), editor.accountId(login)).stream()
                .map(this::project).toList());
    }

    Task create(String login, String workspace, Input input) {
        checkInput(input);
        // 保存可重新授权的会话引用。助手内容只在当前仍可读时读取。
        if (input.session() != null) gap(login, workspace, input);
        return policy.change(() -> {
            long space = editor.admin(login, workspace).id();
            long actor = editor.accountId(login);
            return insert(space, actor, new Stored(input.kind(), input.title().strip(), input.note(),
                    input.session(), input.turn(), input.finding(), null, null));
        }, ignored -> false);
    }

    /** 一批研究任务先原子登记，再各自调用模型。失败重试时沿用原子任务和已生成的草稿。 */
    List<Task> createBatch(String login, String workspace, String request, Batch batch) {
        if (!isUuid(request) || batch == null || batch.items() == null
                || batch.items().size() < 2 || batch.items().size() > MAX_BATCH_SIZE) {
            throw ApiError.invalid(PublicationErrorCode.TASK_BATCH_SHAPE);
        }
        var specs = new ArrayList<Stored>();
        var titles = new HashSet<String>();
        for (Item item : batch.items()) {
            if (item == null) throw ApiError.invalid(PublicationErrorCode.TASK_BATCH_ITEM);
            var input = new Input(batch.kind(), item.title(), batch.note(), null, null, null);
            checkInput(input);
            DraftEditor.expectedFields(item.type());
            if (!titles.add(item.title().strip().toLowerCase(Locale.ROOT))) throw ApiError.invalid(PublicationErrorCode.TASK_BATCH_TITLE);
            specs.add(new Stored(input.kind(), item.title().strip(), input.note(), null, null, null,
                    request, new Target(item.type(), batch.topic(), batch.domain())));
        }
        return policy.change(() -> {
            long space = editor.admin(login, workspace).id();
            long actor = editor.accountId(login);
            var previous = tasks.batch(space, actor, request);
            if (!previous.isEmpty()) {
                if (!previous.stream().map(row -> json.readValue(row.input(), Stored.class)).toList().equals(specs)) {
                    throw ApiError.batchConflict();
                }
                return previous.stream().map(this::project).toList();
            }
            checkClassification(space, batch.topic(), batch.domain());
            return specs.stream().map(spec -> insert(space, actor, spec)).toList();
        }, ignored -> false);
    }

    /** 仅恢复当前负责人的持久化批次状态。授权资料由编辑者在重试时重新提供。 */
    List<Task> readBatch(String login, String workspace, String request) {
        if (!isUuid(request)) throw ApiError.missing();
        return policy.protect(epoch -> {
            var rows = tasks.batch(editor.admin(login, workspace).id(), editor.accountId(login), request);
            if (rows.isEmpty()) throw ApiError.missing();
            return rows.stream().map(this::project).toList();
        });
    }

    private Task insert(long space, long actor, Stored input) {
        var values = row("space", space, "actor", actor, "kind", input.kind().code(), "title", input.title(),
                "payload", json.writeValueAsString(input));
        tasks.create(values);
        return project(require(space, actor, number(values, "id")));
    }

    private void checkInput(Input input) {
        if (input == null || input.kind() == null || input.title() == null || input.title().isBlank()
                || input.title().strip().length() > 240 || input.note() != null && input.note().length() > 2000) {
            throw ApiError.invalid(PublicationErrorCode.TASK_TASK_TITLE);
        }
    }

    private void checkClassification(long space, String topic, String domain) {
        var release = read.exploreHead(space);
        if (topic == null || domain == null || release == null || !read.catalogAt(space, release.id())
                .path("topics").path(topic).path("domains").has(domain)) throw ApiError.invalid(PublicationErrorCode.TASK_CLASSIFICATION);
    }

    /**
     * 从当前负责人的研究任务生成编辑草稿。模型调用在数据库事务之外执行。
     * 返回后重新检查策略修订和任务状态，再在同一事务保存草稿并登记交付进度。
     */
    Task generate(String login, String workspace, long id, Generate input) {
        if (input == null || input.topic() == null || input.domain() == null || input.material() != null && input.material().length() > 5000) {
            throw ApiError.invalid(PublicationErrorCode.TASK_GENERATION_INPUT);
        }
        var fields = DraftEditor.expectedFields(input.type());
        Work work = policy.protect(epoch -> {
            long space = editor.admin(login, workspace).id();
            long actor = editor.accountId(login);
            checkClassification(space, input.topic(), input.domain());
            return new Work(epoch, space, actor, require(space, actor, id));
        });
        Stored stored = json.readValue(work.task().input(), Stored.class);
        if (stored.target() != null && !stored.target().equals(new Target(input.type(), input.topic(), input.domain()))) {
            throw ApiError.invalid(PublicationErrorCode.TASK_GENERATION_CLASSIFICATION);
        }
        if (work.task().delivery() != null) throw ApiError.changed();
        if (work.task().draftId() != null) return project(work.task());
        var configuration = model.status();
        if (configuration.availability() != AssistantModel.Availability.CONFIGURED) {
            throw ApiError.invalid(PublicationErrorCode.TASK_MODEL_REQUIRED);
        }
        if (configuration.external() && !Boolean.TRUE.equals(input.allowExternal())) {
            throw ApiError.invalid(PublicationErrorCode.TASK_MODEL_CONSENT);
        }
        Input original = stored.input();
        // 关联的助手回答仍须可读。外部请求仅发送编辑者本次确认的任务及资料。
        String context = original.session() == null ? "" : gap(login, workspace, original);
        DraftContent pending;
        try {
            var candidate = model.generateDraft(json.writeValueAsString(row("title", work.task().title(), "type", input.type(),
                    "topic", input.topic(), "note", original.note(), "gap", configuration.external() ? "" : context, "authorizedMaterial", input.material())), fields);
            var body = new TreeMap<String, String>();
            for (String field : fields) body.put(field, candidate.path("fields").path(field).asText(""));
            pending = editor.checked(new DraftContent(work.task().title(), candidate.path("summary").asText(""),
                    candidate.path("scope").asText(""), input.type(), input.topic(), input.domain(), body, List.of()));
        } catch (AssistantModel.Failure failure) {
            throw PublicationProblems.modelFailure(failure);
        }
        DraftEditor.requireComplete(pending);
        return policy.change(() -> {
            if (policy.epoch() != work.epoch()) throw ApiError.changed();
            long space = editor.admin(login, workspace).id();
            long actor = editor.accountId(login);
            var current = require(space, actor, id);
            if (current.delivery() != null) throw ApiError.changed();
            if (current.draftId() != null) return project(current);
            String draft = UUID.randomUUID().toString();
            editor.save(login, workspace, draft, new DraftEditor.Save(0, null, pending));
            // 草稿保存与任务回填必须同时成功，失败时让外层事务回滚，避免产生无归属草稿。
            if (tasks.finish(space, actor, id, draft) != 1) throw ApiError.changed();
            return project(require(space, actor, id));
        }, ignored -> false);
    }

    /** 人工交付可登记探索发行的精确成员，和既有 AI 工作草稿分别保留。 */
    Task complete(String login, String workspace, long id, Complete input) {
        if (input == null || input.release() == null || input.version() == null || input.card() == null
                || input.module() == null || input.module().length() > 191 || !MODULE_ID.matcher(input.module()).matches()) {
            throw ApiError.invalid(PublicationErrorCode.TASK_RECEIPT_EXACT);
        }
        long sequence = AtlasRead.version(input.release().toString());
        String exact = AtlasRead.cardId(input.card()) + "@" + AtlasRead.version(input.version().toString());
        return policy.change(() -> {
            var space = editor.admin(login, workspace);
            long actor = editor.accountId(login);
            var current = require(space.id(), actor, id);
            var task = project(current);
            if (!Set.of(Status.OPEN.code, Status.DONE.code).contains(task.status())) throw ApiError.changed();
            var view = read.projectView(space, login, policy.epoch(), sequence);
            var card = view.byExactRef(exact);
            if (card == null) throw ApiError.missing();
            String topic = input.module().split("\\.", 3)[1];
            if (!view.facets(card).getOrDefault("topic", List.of()).contains(topic)) {
                throw ApiError.invalid(PublicationErrorCode.TASK_RECEIPT_CLASSIFICATION);
            }
            Target target = task.target();
            if (target != null && (!target.type().equals(card.get("type")) || !target.topic().equals(topic)
                    || !target.domain().equals(view.classification(card).get("primaryDomain")))) {
                throw ApiError.invalid(PublicationErrorCode.TASK_RECEIPT_CLASSIFICATION);
            }
            boolean member = false;
            for (var group : view.catalog().path("topics").path(topic).path("moduleGroups")) {
                for (var module : group.path("modules")) {
                    if (input.module().equals(textField(module, "key")) && strings(module.path("refs")).contains(exact)) {
                        member = true;
                    }
                }
            }
            if (!member) throw ApiError.invalid(PublicationErrorCode.TASK_RECEIPT_MEMBERSHIP);
            var receipt = new Receipt(sequence, input.module(), view.ref(card));
            if (receipt.equals(task.delivery())) return task;
            if (task.delivery() != null || tasks.recordDelivery(space.id(), actor, id, json.writeValueAsString(receipt)) != 1) {
                throw ApiError.changed();
            }
            return project(require(space.id(), actor, id));
        }, ignored -> false);
    }

    private String gap(String login, String workspace, Input input) {
        if (input.kind() != Kind.GAP || input.turn() == null || input.finding() == null || input.finding() < 0) {
            throw ApiError.invalid(PublicationErrorCode.TASK_ASSISTANT_GAP);
        }
        return history.savedGap(login, workspace, input.session(), input.turn(), input.finding());
    }

    private ContentTaskMapper.TaskRow require(long space, long actor, long id) {
        var row = tasks.task(space, actor, id);
        if (row == null) throw ApiError.missing();
        return row;
    }

    private Task project(ContentTaskMapper.TaskRow row) {
        var input = json.readValue(row.input(), Stored.class);
        Receipt delivery = row.delivery() == null ? null : json.readValue(row.delivery(), Receipt.class);
        return new Task(row.id(), row.title(), row.kind(), row.status(), input.note(), row.draftId(), input.batch(), input.target(), delivery);
    }
}
