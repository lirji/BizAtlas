package bizatlas.v2.authority.infrastructure;

import bizatlas.v2.authority.application.MembershipRepository;
import bizatlas.v2.authority.domain.ExactKnowledge;
import org.springframework.stereotype.Repository;

/** 通过 V2 独立数据库凭据读取权威结构，供真实隔离库回放。 */
@Repository
class MySqlMembership implements MembershipRepository {
    private final AuthorityMapper mapper;

    MySqlMembership(AuthorityMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public long snapshotEpoch() { return mapper.snapshotEpoch(); }

    @Override
    public long currentEpoch() { return mapper.currentEpoch(); }

    @Override
    public boolean mayReadReference(String login) { return mapper.mayRead(login, ExactKnowledge.WORKSPACE); }

    @Override
    public boolean isMember(ExactKnowledge ref) {
        return mapper.isMember(ExactKnowledge.WORKSPACE, ExactKnowledge.CHANNEL, ref.sequence(), ref.knowledgeId(), ref.version());
    }

    @Override
    public boolean isEdge(ExactKnowledge relation, ExactKnowledge source, ExactKnowledge target) {
        return mapper.isEdge(ExactKnowledge.WORKSPACE, ExactKnowledge.CHANNEL, relation, source, target);
    }
}
