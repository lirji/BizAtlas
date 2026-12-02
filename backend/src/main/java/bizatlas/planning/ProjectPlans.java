package bizatlas.planning;

import bizatlas.AtlasRead;
import bizatlas.ExploreRead;
import com.fasterxml.jackson.annotation.JsonValue;

import bizatlas.identity.PolicyFence;

import bizatlas.common.ApiError;

import static bizatlas.common.Rows.row;

import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.util.*;
import java.util.regex.Pattern;

import static bizatlas.planning.ProjectPlanMapper.*;

/** 保存独立的项目决定。项目只固定发行和系统键，知识始终通过授权读取。 */
@Service
class ProjectPlans {
    private static final int MAX_SYSTEMS = 12;
    private static final int MAX_PROJECTS_PER_LIST = 50;
    private static final String INVALID_RELEASE = "请选择固定的探索发行";
    private static final String INVALID_REVISION = "项目修订无效";
    private static final Pattern KEY = Pattern.compile("[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}");
    private static final Pattern CATALOG_KEY = Pattern.compile("[a-z][a-z0-9.-]{0,120}");

    /** 历史项目快照及 API 以稳定业务码持久化选型决定。 */
    enum Decision {
        REQUIRED("REQUIRED"), RECOMMENDED("RECOMMENDED"), OPTIONAL("OPTIONAL"), UNCONFIRMED("UNCONFIRMED");

        private final String code;

        Decision(String code) { this.code = code; }

        @JsonValue String code() { return code; }
    }
    record Choice(String topic, String module, Decision decision) {}
    record Brief(String goal, String background, String industry, String mode, String terminal, String role, List<Choice> systems) {}
    record Create(String title, long release, Brief context) {}
    record Recommend(long release, Brief context) {}
    record Row(String key, String title, long release, int latestRevision) {}
    record PlannedSystem(Choice choice, Map<String, Object> overview) {}
    record Plan(String key, String title, long release, int revision, int latestRevision, Brief context, List<PlannedSystem> systems) {}
    record Access(PolicyFence.Access workspace, Scope scope) {}

    private final ProjectPlanMapper plans;
    private final AtlasRead knowledge;
    private final ExploreRead explore;
    private final PolicyFence policy;
    private final ObjectMapper json;

    ProjectPlans(ProjectPlanMapper plans, AtlasRead knowledge, ExploreRead explore, PolicyFence policy, ObjectMapper json) {
        this.plans = plans;
        this.knowledge = knowledge;
        this.explore = explore;
        this.policy = policy;
        this.json = json;
    }

    List<Row> list(String login, String workspace) {
        return policy.protect(epoch -> plans.list(access(login, workspace).scope(), MAX_PROJECTS_PER_LIST).stream()
                .map(p -> new Row(p.key(), p.title(), p.release(), p.revision())).toList());
    }

    /** 推荐只读取项目相同用途的发行，不保存或替用户确认选型。 */
    ProjectAdvisor.Advice recommend(String login, String workspace, Recommend input) {
        if (input == null || !AtlasRead.validVersion(input.release())) {
            throw ApiError.invalid(INVALID_RELEASE);
        }
        var brief = checked(input.context());
        return policy.protect(epoch -> {
            var access = access(login, workspace);
            return ProjectAdvisor.recommend(knowledge.projectView(access.workspace(), login, epoch, input.release()), input.release(), brief);
        });
    }

    /** 采用客户端稳定请求 ID 创建，使同一操作在响应丢失后可以安全重放。 */
    Plan create(String login, String workspace, String key, Create create) {
        validateKey(key);
        if (create == null || !AtlasRead.validVersion(create.release())) throw ApiError.invalid(INVALID_RELEASE);
        String title = text(create.title(), 240, true);
        Brief brief = checked(create.context());
        return policy.change(() -> {
            var access = access(login, workspace);
            var scope = access.scope();
            var project = plans.project(scope, key);
            long epoch = policy.epoch();
            if (project != null) {
                var initial = plans.snapshot(project.id(), 1);
                if (!project.title().equals(title) || project.release() != create.release() || !same(initial, brief)) throw ApiError.projectConflict();
                return view(access, login, epoch, project, initial, false);
            }
            var view = knowledge.projectView(access.workspace(), login, epoch, create.release());
            validateSystems(view, brief);
            plans.create(scope, key, title, create.release());
            project = require(scope, key);
            plans.append(project.id(), 1, key, json.writeValueAsString(brief));
            return view(access, login, epoch, project, plans.snapshot(project.id(), 1), false);
        }, ignored -> false);
    }

    /** 修订 CAS 和历史写入在同一事务完成。请求重放返回原修订。 */
    Plan save(String login, String workspace, String key, int expected, String request, Brief input) {
        validateKey(key);
        validateKey(request);
        if (expected < 1 || expected == Integer.MAX_VALUE) throw ApiError.invalid(INVALID_REVISION);
        Brief brief = checked(input);
        return policy.change(() -> {
            var access = access(login, workspace);
            var project = require(access.scope(), key);
            long epoch = policy.epoch();
            var replay = plans.replay(project.id(), request);
            if (replay != null) {
                if (replay.revision() != expected + 1 || !same(replay, brief)) throw ApiError.projectConflict();
                return view(access, login, epoch, project, replay, false);
            }
            if (project.revision() != expected) throw ApiError.projectConflict();
            validateSystems(knowledge.projectView(access.workspace(), login, epoch, project.release()), brief);
            if (plans.advance(access.scope(), project.id(), expected) != 1) throw ApiError.projectConflict();
            plans.append(project.id(), expected + 1, request, json.writeValueAsString(brief));
            return view(access, login, epoch, require(access.scope(), key), plans.snapshot(project.id(), expected + 1), false);
        }, ignored -> false);
    }

    Plan read(String login, String workspace, String key, Integer revision, boolean export) {
        validateKey(key);
        if (revision != null && revision < 1) throw ApiError.invalid(INVALID_REVISION);
        return policy.protect(epoch -> {
            var access = access(login, workspace);
            var project = require(access.scope(), key);
            var snapshot = plans.snapshot(project.id(), revision == null ? project.revision() : revision);
            if (snapshot == null) throw ApiError.missing();
            return view(access, login, epoch, project, snapshot, export);
        });
    }

    private Plan view(Access access, String login, long epoch, Project project, Snapshot snapshot, boolean export) {
        var brief = json.readValue(snapshot.data(), Brief.class);
        var view = knowledge.projectView(access.workspace(), login, epoch, project.release());
        var systems = new ArrayList<PlannedSystem>();
        for (var choice : brief.systems()) {
            var overview = explore.projectModule(view, choice.topic(), choice.module());
            if (export && overview != null) overview = exportOverview(overview);
            systems.add(new PlannedSystem(choice, overview));
        }
        return new Plan(project.key(), project.title(), project.release(), snapshot.revision(), project.revision(), brief, systems);
    }

    private Map<String, Object> exportOverview(Map<String, Object> overview) {
        // 交付索引保留已授权的精确引用，正文和附件继续走知识包许可检查。
        var references = ((List<?>) overview.get("knowledge")).stream().map(Map.class::cast)
                .map(card -> row("ref", card.get("ref"), "title", card.get("title"), "type", card.get("type"))).toList();
        return row("key", overview.get("key"), "title", overview.get("title"), "counts", overview.get("counts"),
                "references", references, "gaps", overview.get("gaps"), "dependencies", overview.get("dependencies"));
    }

    private void validateSystems(AtlasRead.View view, Brief brief) {
        for (var choice : brief.systems()) {
            if (explore.projectModule(view, choice.topic(), choice.module()) == null) {
                throw ApiError.invalid("请选择该发行仍可读的业务系统");
            }
        }
    }

    private boolean same(Snapshot snapshot, Brief brief) {
        return brief.equals(json.readValue(snapshot.data(), Brief.class));
    }

    private Brief checked(Brief input) {
        if (input == null || input.systems() == null || input.systems().size() > MAX_SYSTEMS) {
            throw ApiError.invalid("填写项目目标并选择最多 12 个业务系统");
        }
        Set<String> ids = new HashSet<>();
        for (var item : input.systems()) {
            if (item == null || item.decision() == null || !catalogKey(item.topic()) || !catalogKey(item.module()) || !ids.add(item.module())) {
                throw ApiError.invalid("业务系统或选型决定无效");
            }
        }
        return new Brief(text(input.goal(), 1600, true), text(input.background(), 1600, false),
                text(input.industry(), 100, false), text(input.mode(), 100, false),
                text(input.terminal(), 100, false), text(input.role(), 100, false), List.copyOf(input.systems()));
    }

    private boolean catalogKey(String key) { return key != null && CATALOG_KEY.matcher(key).matches(); }

    private Project require(Scope scope, String key) {
        var project = plans.project(scope, key);
        if (project == null) throw ApiError.missing();
        return project;
    }

    private Access access(String login, String workspace) {
        var access = policy.require(login, workspace);
        var actor = policy.actor(login);
        return new Access(access, new Scope(access.id(), actor.id()));
    }

    private void validateKey(String key) {
        if (key == null || !KEY.matcher(key).matches()) throw ApiError.invalid("项目或请求标识无效");
    }

    private String text(String raw, int max, boolean required) {
        String value = raw == null ? "" : raw.strip();
        if (required && value.isEmpty() || value.length() > max) throw ApiError.invalid("填写必填项目字段并检查文字长度");
        return value;
    }
}
