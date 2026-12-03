package bizatlas.v2.authority.application;

import java.util.List;

import bizatlas.contract.error.BusinessException;
import bizatlas.v2.authority.domain.ExactKnowledge;
import bizatlas.v2.authority.domain.IdentitySubject;
import bizatlas.v2.authority.domain.PublicationErrorCode;
import org.springframework.stereotype.Service;

/** 仅在当前参考知识管理员权限和精确发行成员均有效时回执可用的起草基准。 */
@Service
public class VerifyIssuedDraftBases {
    private final VerifyMembership policy;
    private final GovernanceRepository governance;
    private final IssuedDraftBaseStore members;

    VerifyIssuedDraftBases(VerifyMembership policy, GovernanceRepository governance, IssuedDraftBaseStore members) {
        this.policy = policy;
        this.governance = governance;
        this.members = members;
    }

    /** 与当前授权共用权威策略快照，拒绝以曾经的阅读权限启动编辑。 */
    public VerifyMembership.Read<List<Allowed>> verify(IdentitySubject subject, List<ExactKnowledge> candidates) {
        return policy.protect(subject, () -> {
            var author = governance.administrator(subject);
            if (author == null) throw new BusinessException(PublicationErrorCode.FORBIDDEN);
            return members.available(author.workspaceId(), candidates).stream()
                    .map(row -> new Allowed(row.knowledgeId(), row.version(), row.sequence(), row.type())).toList();
        });
    }

    /** 只返回跨服务稳定标识和知识类型，便于生产端保持工作稿的精确基准。 */
    public record Allowed(String id, long version, long release, String type) {}
}
