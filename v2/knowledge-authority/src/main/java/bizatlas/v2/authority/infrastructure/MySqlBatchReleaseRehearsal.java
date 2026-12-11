package bizatlas.v2.authority.infrastructure;

import java.util.Map;

import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import bizatlas.contract.error.BusinessException;
import bizatlas.v2.authority.application.BatchPublicationStore;
import bizatlas.v2.authority.application.BatchReleaseRehearsal;
import bizatlas.v2.authority.application.GovernanceRepository.Administrator;
import bizatlas.v2.authority.domain.ExactKnowledge;
import bizatlas.v2.authority.domain.PublicationErrorCode;
import bizatlas.v2.contracts.ExplorationBatchEvent;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 演练、投影准备和发行使用同一套权威装配规则，各用例决定提交边界。 */
@Repository
@Transactional(propagation = Propagation.MANDATORY)
class MySqlBatchReleaseRehearsal implements BatchReleaseRehearsal, BatchPublicationStore {
    private static final String REHEARSAL_REASON = "隔离批次安装演练";
    private final ReviewReleaseMapper releases;
    private final BatchReviewMapper batches;
    private final BatchKnowledgeMaterializer materializer;
    private final BatchComposition composition;
    private final BatchProjectionInputs projectionInputs;
    private final GovernanceMapper governance;
    private final ObjectMapper json;

    MySqlBatchReleaseRehearsal(ReviewReleaseMapper releases, BatchReviewMapper batches,
            BatchKnowledgeMaterializer materializer, BatchComposition composition, BatchProjectionInputs projectionInputs,
            GovernanceMapper governance, ObjectMapper json) {
        this.releases = releases;
        this.batches = batches;
        this.materializer = materializer;
        this.composition = composition;
        this.projectionInputs = projectionInputs;
        this.governance = governance;
        this.json = json;
    }

    @Override
    public Assembly assemble(Administrator publisher, long base, long candidate, JsonNode payload, boolean includeInputs) {
        return install(publisher, base, candidate, payload, includeInputs, REHEARSAL_REASON).assembly();
    }

    @Override
    public Installed install(Administrator actor, long base, long candidate, JsonNode payload, String reason) {
        var draft = install(actor, base, candidate, payload, true, reason);
        return new Installed(draft.baseManifestId(), draft.candidateManifestId(), Map.of(
                "search", json.valueToTree(draft.assembly().searchRows()),
                "graph", json.valueToTree(draft.assembly().graphEdges()),
                "catalog", json.createArrayNode().add(payload.path("catalog")),
                "media", payload.path("media")));
    }

    private Assembled install(Administrator publisher, long base, long candidate, JsonNode payload, boolean includeInputs,
                               String reason) {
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
        composition.install(publisher, prepared.taxonomyId(), head.manifestId(), manifestId, payload, reason);
        var proofs = projectionInputs.inspect(candidate, payload.path("media"), includeInputs);
        var assembly = new Assembly(batches.counts(manifestId), proofs.inputs(), proofs.searchRows(), proofs.graphEdges());
        return new Assembled(head.manifestId(), manifestId, assembly);
    }

    /** 指针与策略修订共用调用方的发行事务，与证据事件的落库一并提交。 */
    @Override
    public void publish(Administrator actor, Installed installed) {
        requireOne(releases.selectHead(actor, ExactKnowledge.CHANNEL, installed.baseManifestId(), installed.candidateManifestId()));
        requireOne(governance.advancePolicy());
    }

    /** 只撤回仍在当前指针上的批次，后续发行需先处理其精确依赖。 */
    @Override
    public void withdraw(Administrator actor, long base, long candidate) {
        var head = releases.head(actor, ExactKnowledge.CHANNEL);
        var previous = batches.activeManifest(actor, base);
        if (head == null || head.sequence() != candidate || previous == null) {
            throw new BusinessException(PublicationErrorCode.CONFLICT);
        }
        requireOne(releases.selectHead(actor, ExactKnowledge.CHANNEL, head.manifestId(), previous));
        requireOne(batches.withdrawManifest(actor, head.manifestId()));
        requireOne(governance.advancePolicy());
    }

    @Override
    public Recorded previous(Administrator actor, String action, String key) {
        return batches.previous(actor, action, key);
    }

    @Override
    public boolean hasAudit(Administrator actor, long batchId, String action) {
        return batches.hasAudit(actor, batchId, action);
    }

    @Override
    public void record(Administrator actor, String action, String key, byte[] requestSha,
                       ExplorationBatchEvent event, String reason, String reviewMode, boolean personalPublicationConfirmed) {
        requireOne(batches.audit(actor, action, key, requestSha, event, reason, reviewMode, personalPublicationConfirmed));
    }

    private static void requireOne(int rows) {
        if (rows != 1) throw new BusinessException(PublicationErrorCode.CONFLICT);
    }

    private record Assembled(long baseManifestId, long candidateManifestId, Assembly assembly) {}
}
