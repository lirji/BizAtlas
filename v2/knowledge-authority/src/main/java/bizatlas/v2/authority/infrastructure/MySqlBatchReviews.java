package bizatlas.v2.authority.infrastructure;

import org.springframework.stereotype.Repository;

import bizatlas.contract.error.BusinessException;
import bizatlas.v2.authority.application.BatchReviewStore;
import bizatlas.v2.authority.application.GovernanceRepository.Administrator;
import bizatlas.v2.authority.domain.PublicationErrorCode;

/** 把冻结审核及其回执写入知识权威库，沿用调用者的治理事务。 */
@Repository
class MySqlBatchReviews implements BatchReviewStore {
    private final BatchReviewMapper mapper;

    MySqlBatchReviews(BatchReviewMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public Long current(Administrator actor) {
        return mapper.current(actor);
    }

    @Override
    public long highestIssued(Administrator actor) {
        return mapper.highestIssued(actor);
    }

    @Override
    public Entry bySubmission(Administrator actor, String key) {
        return mapper.bySubmission(actor, key);
    }

    @Override
    public Entry byDecision(Administrator actor, String key) {
        return mapper.byDecision(actor, key);
    }

    @Override
    public Entry byId(Administrator actor, long id) {
        return mapper.byId(actor, id);
    }

    @Override
    public byte[] payload(Administrator actor, long id) {
        var row = mapper.payload(actor, id);
        return row == null ? null : row.payload();
    }

    @Override
    public long add(Administrator actor, String key, long base, long candidate, byte[] sha, byte[] payload) {
        var generated = new ReviewReleaseMapper.GeneratedId();
        if (mapper.add(actor, key, base, candidate, sha, payload, generated) != 1) {
            throw new BusinessException(PublicationErrorCode.CONFLICT);
        }
        return generated.getId();
    }

    @Override
    public boolean decide(Administrator actor, long id, String key, String status, String reason) {
        return mapper.decide(actor, id, key, status, reason) == 1;
    }

    @Override
    public boolean decidePersonally(Administrator actor, long id, String key, String status, String reason,
                                    byte[] qualitySha, String qualityReport) {
        return mapper.decidePersonally(actor, id, key, status, reason, qualitySha, qualityReport) == 1;
    }

    @Override
    public boolean hasActiveReviewer(Administrator actor, long id) {
        return mapper.hasActiveReviewer(actor, id);
    }

    @Override
    public boolean hasActivePersonalConfirmer(Administrator actor, long id) {
        return mapper.hasActivePersonalConfirmer(actor, id);
    }
}
