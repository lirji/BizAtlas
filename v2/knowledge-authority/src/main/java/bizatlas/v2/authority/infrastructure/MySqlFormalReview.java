package bizatlas.v2.authority.infrastructure;

import java.util.List;

import bizatlas.v2.authority.application.FormalComposition;
import bizatlas.v2.authority.application.FormalReview;
import bizatlas.v2.authority.application.FormalReviewStore;
import bizatlas.v2.authority.application.GovernanceRepository.Administrator;
import bizatlas.v2.authority.domain.ExactKnowledge;
import bizatlas.v2.authority.domain.PublicationErrorCode;
import bizatlas.v2.authority.domain.ReadingPurpose;
import org.springframework.stereotype.Repository;

/** 参考空间正式头与探索头独立，已确认的精确成员仍使用已有清单和审计表。 */
@Repository
class MySqlFormalReview implements FormalReviewStore {
    private static final String CHANNEL = ReadingPurpose.FORMAL_REVIEW.channel();
    private static final String PUBLISHED = "FORMAL_PUBLISHED";
    private static final String RELATION = "RELATION";
    private static final String COLLECTION = "COLLECTION";
    private final FormalReviewMapper formal;
    private final FormalCompositionMapper compositions;
    private final ReviewReleaseMapper releases;
    private final GovernanceMapper governance;

    MySqlFormalReview(FormalReviewMapper formal, FormalCompositionMapper compositions, ReviewReleaseMapper releases, GovernanceMapper governance) {
        this.formal = formal;
        this.compositions = compositions;
        this.releases = releases;
        this.governance = governance;
    }

    @Override public Candidate candidate(Administrator actor, long reviewId) { return formal.candidate(actor, reviewId); }
    @Override public List<Evidence> evidence(Administrator actor, long versionId) { return formal.evidence(actor, versionId); }

    @Override
    public FormalComposition composition(Administrator actor, Candidate candidate, FormalComposition.Selection selection) {
        var relation = compositions.relation(actor, candidate, selection.relation(), CHANNEL);
        var bundle = compositions.bundle(actor, candidate, selection.bundle(), CHANNEL);
        if (relation == null || bundle == null) return null;
        return new FormalComposition(relation, bundle, compositions.entries(actor, candidate, bundle.id(), relation.id(), CHANNEL),
                compositions.evidence(actor, relation.id(), bundle.id()));
    }
    @Override public Recorded command(Administrator actor, String action, String key) { return formal.command(actor, action, key); }
    @Override public Approval currentApproval(Administrator actor, long reviewId, String action) {
        return formal.currentApproval(actor, reviewId, action);
    }
    @Override public Submission currentSubmission(Administrator actor, long reviewId, String action) {
        return formal.currentSubmission(actor, reviewId, action);
    }
    @Override public Long publishedSequence(Administrator actor, long versionId) {
        return formal.publishedSequence(actor, versionId, CHANNEL);
    }
    @Override public boolean mayCarryForward(Administrator actor, Candidate candidate) {
        return formal.mayCarryForward(actor, candidate, CHANNEL);
    }

    /** 发布复用冻结知识与素材，推进正式清单和披露策略。探索投影的成员集合不受晋级影响。 */
    @Override
    public long publish(Administrator actor, Candidate candidate, FormalComposition composition, String reason) {
        var head = formal.head(actor, CHANNEL);
        long sequence = head == null ? 1L : Math.incrementExact(head.sequence());
        ExactKnowledge.parseNumber(Long.toString(sequence));
        var inserted = new ReviewReleaseMapper.GeneratedId();
        requireOne(releases.manifest(actor, CHANNEL, candidate.taxonomy(), sequence, inserted));
        long manifest = inserted.getId();
        requireOne(formal.markPublished(candidate));
        if (head != null) {
            // 已撤回的精确依赖随新发行移出，避免一个已撤回的组合阻断后续正式发行。历史成员留在原清单。
            formal.copyActive(head.manifest(), manifest, candidate.itemId());
            compositions.copyRelations(head.manifest(), manifest);
            compositions.copyBundles(head.manifest(), manifest);
        }
        requireOne(releases.include(manifest, candidate.itemId(), candidate.versionId()));
        if (composition != null) includeComposition(actor, manifest, composition, reason);
        requireOne(head == null ? formal.firstHead(actor, CHANNEL, manifest)
                : releases.selectHead(actor, CHANNEL, head.manifest(), manifest));
        requireOne(governance.addDecision(actor, candidate.versionId(), PUBLISHED, reason));
        requireOne(governance.advancePolicy());
        return sequence;
    }

    private void includeComposition(Administrator actor, long manifest, FormalComposition composition, String reason) {
        long relation = composition.relation().id();
        long bundle = composition.bundle().id();
        requireOne(compositions.publishRelation(actor, relation));
        requireOne(compositions.publishBundle(actor, bundle));
        requireOne(compositions.includeRelation(manifest, relation));
        requireOne(compositions.includeBundle(manifest, bundle));
        requireOne(compositions.record(actor, RELATION, relation, PUBLISHED, reason));
        requireOne(compositions.record(actor, COLLECTION, bundle, PUBLISHED, reason));
    }

    @Override
    public void audit(Administrator actor, FormalReview.Command command, FormalReview.Action action, byte[] digest,
                      FormalReview.Receipt receipt, String evidenceDigest) {
        requireOne(formal.audit(actor, command, action.code, digest, receipt, evidenceDigest));
    }

    private static void requireOne(int rows) {
        if (rows != 1) throw new FormalReview.Rejected(PublicationErrorCode.CONFLICT);
    }
}
