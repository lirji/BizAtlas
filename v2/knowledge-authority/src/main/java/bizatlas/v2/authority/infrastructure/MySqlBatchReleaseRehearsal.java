package bizatlas.v2.authority.infrastructure;

import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import bizatlas.contract.error.BusinessException;
import bizatlas.v2.authority.application.BatchReleaseRehearsal;
import bizatlas.v2.authority.application.GovernanceRepository.Administrator;
import bizatlas.v2.authority.domain.ExactKnowledge;
import bizatlas.v2.authority.domain.PublicationErrorCode;
import tools.jackson.databind.JsonNode;

/** 按权威清单的真实外键和唯一约束装配完整候选，事务由隔离演练用例回滚。 */
@Repository
class MySqlBatchReleaseRehearsal implements BatchReleaseRehearsal {
    private static final String REHEARSAL_REASON = "隔离批次安装演练";
    private final ReviewReleaseMapper releases;
    private final BatchReviewMapper batches;
    private final BatchKnowledgeMaterializer materializer;
    private final BatchComposition composition;
    private final BatchProjectionInputs projectionInputs;

    MySqlBatchReleaseRehearsal(ReviewReleaseMapper releases, BatchReviewMapper batches,
            BatchKnowledgeMaterializer materializer, BatchComposition composition, BatchProjectionInputs projectionInputs) {
        this.releases = releases;
        this.batches = batches;
        this.materializer = materializer;
        this.composition = composition;
        this.projectionInputs = projectionInputs;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Assembly assemble(Administrator publisher, long base, long candidate, JsonNode payload, boolean includeInputs) {
        var head = releases.head(publisher, ExactKnowledge.CHANNEL);
        if (head == null || head.sequence() != base) throw new BusinessException(PublicationErrorCode.CONFLICT);
        var prepared = materializer.materialize(publisher.workspaceId(), publisher.accountId(), head.taxonomyId(), payload);
        var generated = new ReviewReleaseMapper.GeneratedId();
        requireOne(releases.manifest(publisher, ExactKnowledge.CHANNEL, prepared.taxonomyId(), candidate, generated));
        long manifestId = generated.getId();
        var changed = prepared.cards().values().stream().map(BatchKnowledgeMaterializer.CardRef::itemId).sorted().toList();
        batches.copyCards(head.manifestId(), manifestId, changed);
        for (var card : prepared.cards().values()) {
            requireOne(releases.include(manifestId, card.itemId(), card.versionId()));
        }
        if (batches.regressesCards(head.manifestId(), manifestId)) {
            throw new BusinessException(PublicationErrorCode.CONFLICT);
        }
        composition.install(publisher, prepared.taxonomyId(), head.manifestId(), manifestId, payload, REHEARSAL_REASON);
        var proofs = projectionInputs.inspect(candidate, payload.path("media"), includeInputs);
        return new Assembly(batches.counts(manifestId), proofs.inputs(), proofs.searchRows(), proofs.graphEdges());
    }

    private static void requireOne(int rows) {
        if (rows != 1) throw new BusinessException(PublicationErrorCode.CONFLICT);
    }
}
