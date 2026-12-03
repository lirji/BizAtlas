package bizatlas.planning;

import java.util.*;

import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import bizatlas.common.ApiError;
import bizatlas.common.RequestIds;
import bizatlas.identity.PolicyFence;
import bizatlas.knowledge.AtlasRead;
import bizatlas.knowledge.ExploreRead;
import bizatlas.projectcontext.ProjectContext;
import bizatlas.projectcontext.ProjectContext.Choice;
import bizatlas.projectcontext.ProjectContextRules;
import bizatlas.projectcontext.ProjectRecommendations.Advice;

import static bizatlas.common.Rows.row;
import static bizatlas.planning.ProjectPlanMapper.*;

/** 保存独立的项目决定。项目只固定发行和系统键，知识始终通过授权读取。 */
@Service
class ProjectPlans {
    private static final int MAX_PROJECTS_PER_LIST = 50;

    record Create(String title, long release, ProjectContext context) {}
    record Recommend(long release, ProjectContext context) {}
    record Row(String key, String title, long release, int latestRevision) {}
    record PlannedSystem(Choice choice, Map<String, Object> overview) {}
    record Plan(String key, String title, long release, int revision, int latestRevision, ProjectContext context, List<PlannedSystem> systems) {}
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
    Advice recommend(String login, String workspace, Recommend input) {
        if (input == null || !AtlasRead.validVersion(input.release())) {
            throw ApiError.invalid(PlanningErrorCode.INVALID_RELEASE);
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
        if (create == null || !AtlasRead.validVersion(create.release())) throw ApiError.invalid(PlanningErrorCode.INVALID_RELEASE);
        String title = checkedTitle(create.title());
        ProjectContext brief = checked(create.context());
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
    Plan save(String login, String workspace, String key, int expected, String request, ProjectContext input) {
        validateKey(key);
        validateKey(request);
        if (expected < 1 || expected == Integer.MAX_VALUE) throw ApiError.invalid(PlanningErrorCode.INVALID_REVISION);
        ProjectContext brief = checked(input);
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
        if (revision != null && revision < 1) throw ApiError.invalid(PlanningErrorCode.INVALID_REVISION);
        return policy.protect(epoch -> {
            var access = access(login, workspace);
            var project = require(access.scope(), key);
            var snapshot = plans.snapshot(project.id(), revision == null ? project.revision() : revision);
            if (snapshot == null) throw ApiError.missing();
            return view(access, login, epoch, project, snapshot, export);
        });
    }

    private Plan view(Access access, String login, long epoch, Project project, Snapshot snapshot, boolean export) {
        var brief = json.readValue(snapshot.data(), ProjectContext.class);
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

    private void validateSystems(AtlasRead.View view, ProjectContext brief) {
        for (var choice : brief.systems()) {
            if (explore.projectModule(view, choice.topic(), choice.module()) == null) {
                throw ApiError.invalid(PlanningErrorCode.UNREADABLE_SYSTEM);
            }
        }
    }

    private boolean same(Snapshot snapshot, ProjectContext brief) {
        return brief.equals(json.readValue(snapshot.data(), ProjectContext.class));
    }

    private ProjectContext checked(ProjectContext input) {
        try {
            return ProjectContextRules.checked(input);
        } catch (ProjectContextRules.Invalid invalid) {
            throw invalidContext(invalid);
        }
    }

    private String checkedTitle(String input) {
        try {
            return ProjectContextRules.title(input);
        } catch (ProjectContextRules.Invalid invalid) {
            throw invalidContext(invalid);
        }
    }

    private ApiError.Problem invalidContext(ProjectContextRules.Invalid invalid) {
        return ApiError.invalid(switch (invalid.reason()) {
            case CONTEXT -> PlanningErrorCode.INVALID_CONTEXT;
            case CHOICE -> PlanningErrorCode.INVALID_SYSTEM_CHOICE;
            case TEXT -> PlanningErrorCode.INVALID_CONTEXT_TEXT;
        }, invalid);
    }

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
        if (!RequestIds.isUuid(key)) throw ApiError.invalid(PlanningErrorCode.INVALID_PROJECT_OR_REQUEST_ID);
    }
}
