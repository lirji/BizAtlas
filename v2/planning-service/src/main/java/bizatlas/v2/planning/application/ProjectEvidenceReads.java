package bizatlas.v2.planning.application;

import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;

import bizatlas.contract.error.BusinessException;
import bizatlas.projectcontext.ProjectContext;
import bizatlas.projectcontext.ProjectContextRules;
import bizatlas.v2.planning.ProjectEvidenceErrorCode;
import bizatlas.v2.planning.application.ProjectKnowledgeEvidence.Overview;
import bizatlas.v2.planning.application.ProjectKnowledgeEvidence.Selection;
import bizatlas.v2.planning.application.ProjectReadStore.Revision;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/** 项目与知识分属两个服务。交付前分别复核项目归属和权威策略修订。 */
@Service
public class ProjectEvidenceReads {
    private final ProjectReads projects;
    private final ProjectKnowledgeEvidence knowledge;
    private final ObjectMapper json;

    ProjectEvidenceReads(ProjectReads projects, ProjectKnowledgeEvidence knowledge, ObjectMapper json) {
        this.projects = projects;
        this.knowledge = knowledge;
        this.json = json;
    }

    /** 两次项目读取之间只请求冻结选型的知识，不把项目目标、背景和账号信息送往对外服务。 */
    public Evidence read(String issuer, String subject, String bearer, String workspace, String key, int revision) {
        var initial = require(projects.evidenceRevision(issuer, subject, bearer, workspace, key, revision));
        var before = initial.value();
        var context = ProjectContextRules.checked(json.readValue(before.contextJson(), ProjectContext.class));
        var systems = context.systems().stream().map(choice -> new Selection(choice.topic(), choice.module())).toList();
        var snapshot = knowledge.snapshot(bearer, initial.scope().workspaceKey(), before.release(), systems);
        if (snapshot == null || snapshot.release() != before.release() || snapshot.policyEpoch() < 1 || snapshot.modules() == null) {
            throw new BusinessException(ProjectWrites.Reason.UNAVAILABLE);
        }
        var modules = snapshot.modules().stream().filter(module -> systems.contains(module.system()))
                .collect(Collectors.toMap(Overview::system, Function.identity()));
        var confirmed = require(projects.evidenceRevision(issuer, subject, bearer, workspace, key, revision));
        var current = confirmed.value();
        if (!initial.scope().equals(confirmed.scope()) || !sameRevision(before, current)
                || !knowledge.current(bearer, confirmed.scope(), before.release(), snapshot.policyEpoch())) {
            throw new BusinessException(ProjectEvidenceErrorCode.EVIDENCE_CHANGED);
        }
        var chosen = context.systems().stream()
                .map(choice -> new PlannedSystem(choice, modules.get(new Selection(choice.topic(), choice.module())))).toList();
        return new Evidence(current.key(), current.title(), confirmed.scope().workspaceKey(), current.release(),
                current.revision(), current.latestRevision(), context, chosen);
    }

    private static boolean sameRevision(Revision before, Revision current) {
        return before.release() == current.release() && before.revision() == current.revision()
                && before.key().equals(current.key()) && before.title().equals(current.title())
                && before.contextJson().equals(current.contextJson());
    }

    private static ProjectReads.Scoped<Revision> require(ProjectReads.Read<ProjectReads.Scoped<Revision>> read) {
        return switch (read.decision()) {
            case FOUND -> read.value();
            case FORBIDDEN -> throw new BusinessException(ProjectWrites.Reason.FORBIDDEN);
            case MISSING -> throw new BusinessException(ProjectWrites.Reason.MISSING);
            case UNAVAILABLE -> throw new BusinessException(ProjectWrites.Reason.UNAVAILABLE);
        };
    }

    public record PlannedSystem(ProjectContext.Choice choice, Overview overview) {}
    public record Evidence(String key, String title, String workspace, long release, int revision, int latestRevision,
                           ProjectContext context, List<PlannedSystem> systems) {}
}
