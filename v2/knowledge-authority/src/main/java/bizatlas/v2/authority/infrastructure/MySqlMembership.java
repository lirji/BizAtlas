package bizatlas.v2.authority.infrastructure;

import java.nio.charset.StandardCharsets;
import java.util.List;

import bizatlas.v2.authority.application.MembershipRepository;
import bizatlas.v2.authority.domain.ExactKnowledge;
import bizatlas.v2.authority.domain.IdentitySubject;
import bizatlas.v2.authority.domain.ReferenceIllustration;
import org.springframework.stereotype.Repository;

/** 通过 V2 独立数据库凭据读取权威结构，供真实隔离库回放。 */
@Repository
class MySqlMembership implements MembershipRepository {
    private final AuthorityMapper mapper;
    private final IdentityBindings identities;

    MySqlMembership(AuthorityMapper mapper, IdentityBindings identities) {
        this.mapper = mapper;
        this.identities = identities;
    }

    @Override
    public long snapshotEpoch() { return mapper.snapshotEpoch(); }

    @Override
    public long currentEpoch() { return mapper.currentEpoch(); }

    @Override
    public boolean mayReadReference(IdentitySubject subject) {
        if (identities.fixtureBindings()) {
            String login = identities.subjects().get(subject.value());
            return login != null && mapper.mayRead(login, ExactKnowledge.WORKSPACE);
        }
        return mapper.mayReadBound(
                subject.issuer().getBytes(StandardCharsets.UTF_8),
                subject.value().getBytes(StandardCharsets.UTF_8), ExactKnowledge.WORKSPACE);
    }

    @Override
    public HistoryOwner historyOwner(IdentitySubject subject) {
        return mapper.historyOwner(subject.issuer().getBytes(StandardCharsets.UTF_8),
                subject.value().getBytes(StandardCharsets.UTF_8), ExactKnowledge.WORKSPACE);
    }

    @Override
    public boolean isMember(ExactKnowledge ref) {
        return mapper.isMember(ExactKnowledge.WORKSPACE, ExactKnowledge.CHANNEL, ref.sequence(), ref.knowledgeId(), ref.version());
    }

    @Override
    public boolean isEdge(ExactKnowledge relation, ExactKnowledge source, ExactKnowledge target) {
        return mapper.isEdge(ExactKnowledge.WORKSPACE, ExactKnowledge.CHANNEL, relation, source, target);
    }

    @Override
    public GraphDetail describeEdge(ExactKnowledge relation, ExactKnowledge source, ExactKnowledge target) {
        return mapper.describeEdge(ExactKnowledge.WORKSPACE, ExactKnowledge.CHANNEL, relation, source, target);
    }

    @Override
    public List<GraphEdge> graphRows(long sequence, ExactKnowledge after, int limit) {
        return mapper.graphRows(ExactKnowledge.WORKSPACE, ExactKnowledge.CHANNEL, sequence, after, limit);
    }

    @Override
    public IllustrationBinding referenceIllustration(ReferenceIllustration illustration) {
        return mapper.referenceIllustration(ExactKnowledge.WORKSPACE, ExactKnowledge.CHANNEL, illustration.reference(),
                illustration.assetId(), ReferenceIllustration.REUSE);
    }

    @Override
    public String calculationDefinition(ExactKnowledge reference) {
        return mapper.calculationDefinition(ExactKnowledge.WORKSPACE, ExactKnowledge.CHANNEL, reference);
    }

    @Override
    public SearchDocument searchDocument(ExactKnowledge reference) {
        return mapper.searchDocument(ExactKnowledge.WORKSPACE, ExactKnowledge.CHANNEL, reference);
    }

    @Override
    public List<AnswerDocument> answerDocuments(List<ExactKnowledge> references) {
        if (references.isEmpty()) return List.of();
        return mapper.answerDocuments(ExactKnowledge.WORKSPACE, ExactKnowledge.CHANNEL, references);
    }

    @Override
    public boolean historySourcesAllowed(ExactKnowledge reference) {
        return mapper.historySourcesAllowed(ExactKnowledge.WORKSPACE, ExactKnowledge.CHANNEL, reference);
    }

    @Override
    public List<SearchRow> searchRows(long sequence, String after, int limit) {
        return mapper.searchRows(ExactKnowledge.WORKSPACE, ExactKnowledge.CHANNEL, sequence, after, limit);
    }

    @Override
    public boolean isWithdrawn(ExactKnowledge reference) {
        return mapper.withdrawn(ExactKnowledge.WORKSPACE, ExactKnowledge.CHANNEL, reference);
    }

    @Override
    public boolean hasRelease(long sequence) {
        return mapper.hasRelease(ExactKnowledge.WORKSPACE, ExactKnowledge.CHANNEL, sequence);
    }

    @Override
    public Long headSequence() {
        return mapper.headSequence(ExactKnowledge.WORKSPACE, ExactKnowledge.CHANNEL);
    }

    @Override
    public List<ExactKnowledge> members(long sequence, List<ExactKnowledge> references) {
        return mapper.members(ExactKnowledge.WORKSPACE, ExactKnowledge.CHANNEL, sequence, references);
    }
}
