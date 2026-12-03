package bizatlas.v2.planning.application;

import java.util.List;
import java.util.Map;

import bizatlas.catalog.BusinessVocabulary;
import bizatlas.contract.error.BusinessException;
import bizatlas.projectcontext.ProjectContext;
import bizatlas.projectcontext.ProjectContextRules;
import bizatlas.projectcontext.ProjectRecommendations;
import bizatlas.v2.planning.ProjectEvidenceErrorCode;
import org.springframework.stereotype.Service;

/** 确定性推荐只在规划服务处理简报，依据项目工作空间当前授权的发行。 */
@Service
public class ProjectRecommendationReads {
    private static final long MAX_RELEASE = 0xffff_ffffL;
    private final ProjectReads projects;
    private final ProjectKnowledgeEvidence knowledge;

    ProjectRecommendationReads(ProjectReads projects, ProjectKnowledgeEvidence knowledge) {
        this.projects = projects;
        this.knowledge = knowledge;
    }

    /** 固定实际空间和发行，返回前再次确认授权与知识证据政策版本。 */
    public ProjectRecommendations.Advice recommend(String issuer, String subject, String bearer, String workspace,
                                                    long release, ProjectContext input) {
        if (release < 1 || release > MAX_RELEASE) throw new BusinessException(ProjectWrites.Reason.INVALID);
        var context = ProjectContextRules.checked(input);
        var scope = requireScope(issuer, subject, bearer, workspace, release);
        var received = knowledge.recommendationIndex(bearer, scope.workspaceKey(), release);
        verifyIndex(received, release);
        var advice = ProjectRecommendations.recommend(release, context, received.index().modules(),
                received.index().requirements(), BusinessVocabulary::aliases);
        if (!scope.equals(requireScope(issuer, subject, bearer, workspace, release))
                || !knowledge.current(bearer, scope, release, received.policyEpoch())) {
            throw new BusinessException(ProjectEvidenceErrorCode.EVIDENCE_CHANGED);
        }
        return advice;
    }

    /** 交付选型所需的模块名称与归属，保持引用正文和不必要的证据留在权威端。 */
    public Catalog catalog(String issuer, String subject, String bearer, String workspace, Long release) {
        if (release != null && (release < 1 || release > MAX_RELEASE)) throw new BusinessException(ProjectWrites.Reason.INVALID);
        var scope = requireScope(issuer, subject, bearer, workspace, release);
        var received = knowledge.recommendationIndex(bearer, scope.workspaceKey(), release);
        verifyIndex(received, release);
        if (!scope.equals(requireScope(issuer, subject, bearer, workspace, received.release()))
                || !knowledge.current(bearer, scope, received.release(), received.policyEpoch())) {
            throw new BusinessException(ProjectEvidenceErrorCode.EVIDENCE_CHANGED);
        }
        var topics = received.index().topics();
        return new Catalog(scope.workspaceKey(), received.release(), topics == null ? Map.of() : topics, received.index().modules().stream()
                .map(module -> new CatalogModule(module.topic(), module.key(), module.title())).toList());
    }

    private static void verifyIndex(ProjectKnowledgeEvidence.RecommendationSnapshot received, Long release) {
        if (received == null || received.release() < 1 || received.release() > MAX_RELEASE
                || (release != null && received.release() != release) || received.policyEpoch() < 1 || received.index() == null
                || received.index().modules() == null || received.index().requirements() == null) {
            throw new BusinessException(ProjectWrites.Reason.UNAVAILABLE);
        }
    }

    private ProjectReadStore.Scope requireScope(String issuer, String subject, String bearer, String workspace, Long release) {
        var read = projects.recommendationScope(issuer, subject, bearer, workspace, release);
        return switch (read.decision()) {
            case FOUND -> read.value();
            case MISSING -> throw new BusinessException(ProjectWrites.Reason.MISSING);
            case FORBIDDEN -> throw new BusinessException(ProjectWrites.Reason.FORBIDDEN);
            case UNAVAILABLE -> throw new BusinessException(ProjectWrites.Reason.UNAVAILABLE);
        };
    }

    public record Catalog(String workspace, long release, Map<String, String> topics, List<CatalogModule> modules) {}
    public record CatalogModule(String topic, String key, String title) {}
}
