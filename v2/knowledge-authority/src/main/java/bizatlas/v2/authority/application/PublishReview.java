package bizatlas.v2.authority.application;

import bizatlas.contract.error.BusinessException;
import bizatlas.v2.authority.application.GovernanceRepository.ReviewDuty;
import bizatlas.v2.authority.domain.PublicationErrorCode;

import java.security.MessageDigest;
import java.util.function.Function;

import bizatlas.draft.DraftContent;
import bizatlas.draft.DraftContentRules;
import bizatlas.v2.authority.domain.IdentitySubject;
import bizatlas.v2.authority.domain.ExactKnowledge;
import bizatlas.v2.authority.domain.ReviewDecision;
import bizatlas.v2.authority.domain.ReviewRelease;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/** 审批快照到探索清单的原子发布。 */
@Service
@ConditionalOnProperty(prefix = "bizatlas.authority.governance", name = "enabled", havingValue = "true")
public class PublishReview {
    private final GovernanceRepository governance;
    private final PublishedReviewStore publications;
    private final ObjectMapper json;

    public PublishReview(GovernanceRepository governance, PublishedReviewStore publications, ObjectMapper json) {
        this.governance = governance;
        this.publications = publications;
        this.json = json;
    }

    /** 先锁披露修订再核身份及基准，同一修订的可见性随清单指针一起变更。 */
    @Transactional(timeout = 12)
    public Receipt execute(IdentitySubject caller, String workspace, ReviewRelease command) {
        long epoch = governance.lockPolicy();
        boolean reference = ExactKnowledge.WORKSPACE.equals(workspace);
        var actor = governance.reviewActor(caller, workspace, command.reviewId(), ReviewDuty.PUBLISH, false);
        if (actor == null) {
            throw new Rejected(PublicationErrorCode.FORBIDDEN);
        }
        if (reference == (command.module() != null)) throw new Rejected(PublicationErrorCode.INVALID_RELEASE);
        var previous = governance.previous(actor, command.key().toString(), reference);
        if (previous != null) {
            if (!MessageDigest.isEqual(previous.requestSha(), command.requestDigest())) {
                throw new Rejected(PublicationErrorCode.CONFLICT);
            }
            return new Receipt(previous.eventId(), previous.reviewId(), previous.knowledgeId(), previous.version(),
                    previous.sequence(), previous.epoch());
        }
        var candidate = publications.candidate(actor, command.reviewId());
        if (candidate == null) {
            throw new Rejected(PublicationErrorCode.MISSING);
        }
        if (!ReviewDecision.Action.APPROVE.status.equals(candidate.status()) || !candidate.assetsComplete()) {
            throw new Rejected(PublicationErrorCode.CONFLICT);
        }
        var head = publications.head(actor);
        if (head == null || head.catalog() == null) {
            throw new Rejected(PublicationErrorCode.CONFLICT);
        }
        DraftContent content;
        try {
            content = json.readValue(candidate.payload(), DraftContent.class);
            DraftContentRules.requireComplete(DraftContentRules.checked(content));
        } catch (JacksonException | DraftContentRules.Invalid invalid) {
            throw new Rejected(PublicationErrorCode.INVALID_CONTENT);
        }
        var catalog = json.readTree(head.catalog());
        if (!catalog.path("topics").path(content.topic()).path("domains").has(content.domain())
                || candidate.baseVersionId() != null && !publications.validBase(actor, candidate, content.type())) {
            throw new Rejected(PublicationErrorCode.CONFLICT);
        }
        // 团队更换自己的冻结目录，参考空间仍在同一事务向公共投影写出箱。
        Function<ExactKnowledge, String> teamCatalog = reference ? null
                : exact -> TeamReleaseCatalog.include(catalog, content.topic(), command.module(), exact);
        return publications.install(actor, candidate, head, content, command, Math.incrementExact(epoch), teamCatalog);
    }

    public record Receipt(String eventId, long reviewId, String knowledgeId, long version, long sequence, long policyEpoch) {}

    /** 稳定业务拒绝交由 HTTP 层转换。 */
    public static final class Rejected extends BusinessException {
        public Rejected(PublicationErrorCode error) {
            super(error);
        }
    }
}
