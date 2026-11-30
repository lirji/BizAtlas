package bizatlas;

import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.util.*;

import static bizatlas.AtlasRead.number;
import static bizatlas.SeedData.row;

/** 将缺口或复核事项交给实际编辑者。模型只起草，快照审批仍走编辑流程。 */
@Service
class ContentTasks {
    enum Kind { GAP, QUALITY }
    record Input(Kind kind, String title, String note, String session, String turn, Integer finding) {}
    record Generate(String type, String topic, String domain, String material, Boolean allowExternal) {}
    record Task(long id, String title, String kind, String status, String note, String draftId) {}
    private record Work(long epoch, long space, long actor, ContentTaskMapper.TaskRow task) {}

    private final ContentTaskMapper tasks;
    private final DraftEditor editor;
    private final AssistantHistory history;
    private final AssistantModel model;
    private final AtlasMapper atlas;
    private final PolicyFence policy;
    private final ObjectMapper json;

    ContentTasks(ContentTaskMapper tasks, DraftEditor editor, AssistantHistory history, AssistantModel model,
                 AtlasMapper atlas, PolicyFence policy, ObjectMapper json) {
        this.tasks = tasks;
        this.editor = editor;
        this.history = history;
        this.model = model;
        this.atlas = atlas;
        this.policy = policy;
        this.json = json;
    }

    List<Task> list(String login, String workspace) {
        return policy.protect(epoch -> tasks.tasks(editor.admin(login, workspace).id(), editor.accountId(login)).stream()
                .map(this::project).toList());
    }

    Task create(String login, String workspace, Input input) {
        if (input == null || input.kind() == null || input.title() == null || input.title().isBlank()
                || input.title().strip().length() > 240 || input.note() != null && input.note().length() > 2000) {
            throw ApiError.invalid("请填写任务标题和类型，说明最多 2,000 字");
        }
        // 保存可重新授权的会话引用。助手内容只在当前仍可读时读取。
        if (input.session() != null) gap(login, workspace, input);
        return policy.change(() -> {
            long space = editor.admin(login, workspace).id();
            long actor = editor.accountId(login);
            var values = row("space", space, "actor", actor, "kind", input.kind().name(), "title", input.title().strip(),
                    "payload", json.writeValueAsString(input));
            tasks.create(values);
            return project(require(space, actor, number(values, "id")));
        }, ignored -> false);
    }

    Task generate(String login, String workspace, long id, Generate input) {
        if (input == null || input.topic() == null || input.domain() == null || input.material() != null && input.material().length() > 5000) {
            throw ApiError.invalid("请选择专题、领域与知识类型，已获授权的材料最多 5,000 字");
        }
        var fields = DraftEditor.expectedFields(input.type());
        Work work = policy.protect(epoch -> {
            long space = editor.admin(login, workspace).id();
            long actor = editor.accountId(login);
            var release = atlas.release(space, "EXPLORE", null);
            if (release == null || !json.readTree(atlas.catalog(number(release, "id"), space)).path("topics")
                    .path(input.topic()).path("domains").has(input.domain())) throw ApiError.invalid("请选择当前发行的分类");
            return new Work(epoch, space, actor, require(space, actor, id));
        });
        if (work.task().draftId() != null) return project(work.task());
        var configuration = model.status();
        if (configuration.availability() != AssistantModel.Availability.CONFIGURED) {
            throw ApiError.invalid("候选草稿生成需要已配置且已启用的模型");
        }
        if (configuration.external() && !Boolean.TRUE.equals(input.allowExternal())) {
            throw ApiError.invalid("请先确认本次允许向外部模型发送任务标题、说明与已授权材料");
        }
        Input original = json.readValue(work.task().input(), Input.class);
        // 关联的助手回答仍须可读。外部请求仅发送编辑者本次确认的任务及资料。
        String context = original.session() == null ? "" : gap(login, workspace, original);
        DraftEditor.Content pending;
        try {
            var candidate = model.generateDraft(json.writeValueAsString(row("title", work.task().title(), "type", input.type(),
                    "topic", input.topic(), "note", original.note(), "gap", configuration.external() ? "" : context, "authorizedMaterial", input.material())), fields);
            var body = new TreeMap<String, String>();
            for (String field : fields) body.put(field, candidate.path("fields").path(field).asText(""));
            pending = editor.checked(new DraftEditor.Content(work.task().title(), candidate.path("summary").asText(""),
                    candidate.path("scope").asText(""), input.type(), input.topic(), input.domain(), body, List.of()));
        } catch (AssistantModel.Failure failure) {
            throw new ApiError.Problem(org.springframework.http.HttpStatus.BAD_GATEWAY, failure.issue.name(),
                    "模型未生成可用草稿，建设任务仍可重试");
        }
        DraftEditor.requireComplete(pending);
        return policy.change(() -> {
            if (atlas.epoch() != work.epoch()) throw ApiError.changed();
            long space = editor.admin(login, workspace).id();
            long actor = editor.accountId(login);
            var current = require(space, actor, id);
            if (current.draftId() != null) return project(current);
            String draft = UUID.randomUUID().toString();
            editor.save(login, workspace, draft, new DraftEditor.Save(0, null, pending));
            if (tasks.finish(space, actor, id, draft) != 1) throw ApiError.changed();
            return project(require(space, actor, id));
        }, ignored -> false);
    }

    private String gap(String login, String workspace, Input input) {
        if (input.kind() != Kind.GAP || input.turn() == null || input.finding() == null || input.finding() < 0) {
            throw ApiError.invalid("请选择已保存回答中的知识缺口");
        }
        var turn = history.get(login, workspace, input.session()).turns().stream().filter(row -> row.id().equals(input.turn()))
                .findFirst().orElseThrow(ApiError::missing);
        if (turn.answer() == null) throw ApiError.changed();
        var findings = turn.answer().findings();
        int index = input.finding();
        if (turn.answer().status() == BusinessAssistant.Result.NO_MATCH && index == 0) return "未命中可用知识。用户问题 " + turn.question();
        if (index >= findings.size() || findings.get(index).kind() != BusinessAssistant.Kind.GAP) throw ApiError.missing();
        return findings.get(index).text();
    }

    private ContentTaskMapper.TaskRow require(long space, long actor, long id) {
        var row = tasks.task(space, actor, id);
        if (row == null) throw ApiError.missing();
        return row;
    }

    private Task project(ContentTaskMapper.TaskRow row) {
        var input = json.readValue(row.input(), Input.class);
        return new Task(row.id(), row.title(), row.kind(), row.status(), input.note(), row.draftId());
    }
}
