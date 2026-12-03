package bizatlas.v2.planning.application;

import bizatlas.catalog.BusinessVocabulary;
import bizatlas.contract.error.BusinessException;
import bizatlas.projectcontext.ProjectContext;
import bizatlas.projectcontext.ProjectContextRules;
import bizatlas.projectcontext.ProjectRecommendations;
import bizatlas.v2.planning.ProjectEvidenceErrorCode;
import org.springframework.stereotype.Service;

/** 确定性推荐只在规划服务处理简报，依据实时核验的参考发行，不保存项目或选型。 */
@Service
public class ProjectRecommendationReads {
    private static final long MAX_RELEASE = 0xffff_ffffL;
    private final ProjectReads projects;
    private final ProjectKnowledgeEvidence knowledge;

    ProjectRecommendationReads(ProjectReads projects, ProjectKnowledgeEvidence knowledge) {
        this.projects = projects;
        this.knowledge = knowledge;
    }

    /** 固定发行和参考空间，返回前再次确认空间授权与知识证据政策版本。 */
    public ProjectRecommendations.Advice recommend(String issuer, String subject, String bearer, String workspace,
                                                    long release, ProjectContext input) {
        if (release < 1 || release > MAX_RELEASE) throw new BusinessException(ProjectWrites.Reason.INVALID);
        var context = ProjectContextRules.checked(input);
        requireReference(issuer, subject, bearer, workspace, release);
        var received = knowledge.recommendationIndex(bearer, release);
        if (received == null || received.release() != release || received.policyEpoch() < 1 || received.index() == null
                || received.index().modules() == null || received.index().requirements() == null) {
            throw new BusinessException(ProjectWrites.Reason.UNAVAILABLE);
        }
        var advice = ProjectRecommendations.recommend(release, context, received.index().modules(),
                received.index().requirements(), BusinessVocabulary::aliases);
        requireReference(issuer, subject, bearer, workspace, release);
        if (!knowledge.current(bearer, release, received.policyEpoch())) {
            throw new BusinessException(ProjectEvidenceErrorCode.EVIDENCE_CHANGED);
        }
        return advice;
    }

    private void requireReference(String issuer, String subject, String bearer, String workspace, long release) {
        var read = projects.referenceAccess(issuer, subject, bearer, workspace, release);
        switch (read.decision()) {
            case FOUND -> {
                if (!Boolean.TRUE.equals(read.value())) {
                    throw new BusinessException(ProjectEvidenceErrorCode.EVIDENCE_SCOPE_UNAVAILABLE);
                }
            }
            case MISSING -> throw new BusinessException(ProjectWrites.Reason.MISSING);
            case FORBIDDEN -> throw new BusinessException(ProjectWrites.Reason.FORBIDDEN);
            case UNAVAILABLE -> throw new BusinessException(ProjectWrites.Reason.UNAVAILABLE);
        }
    }
}
