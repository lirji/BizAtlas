package bizatlas.v2.authority.application;

import bizatlas.contract.error.BusinessException;
import bizatlas.v2.authority.domain.ExactKnowledge;
import bizatlas.v2.authority.domain.IdentitySubject;
import bizatlas.v2.authority.domain.PublicationErrorCode;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/** 同一权威快照核对验收的精确知识、分类及冻结模块成员，只返回核验结果。 */
@Service
public class VerifyContentTaskDelivery {
    private final VerifyMembership policy;
    private final GovernanceRepository governance;
    private final PublicationReadStore publication;
    private final ObjectMapper json;

    VerifyContentTaskDelivery(VerifyMembership policy, GovernanceRepository governance, PublicationReadStore publication,
                              ObjectMapper json) {
        this.policy = policy;
        this.governance = governance;
        this.publication = publication;
        this.json = json;
    }

    /** 当前参考空间管理员才可用探索发行完成建设任务。 */
    public VerifyMembership.Read<Outcome> verify(IdentitySubject subject, ExactKnowledge exact, String module, Target target) {
        return policy.protect(subject, () -> {
            if (governance.administrator(subject) == null) throw new BusinessException(PublicationErrorCode.FORBIDDEN);
            var entry = publication.entry(exact, ExactKnowledge.CHANNEL);
            String topic = module.split("\\.", 3)[1];
            var catalog = publication.topic(exact.sequence(), topic);
            if (entry == null || catalog == null) return null;
            String ref = exact.knowledgeId() + "@" + exact.version();
            boolean member = json.readTree(catalog).path("moduleGroups").valueStream()
                    .flatMap(group -> group.path("modules").valueStream()).filter(item -> module.equals(item.path("key").asText()))
                    .flatMap(item -> item.path("refs").valueStream()).anyMatch(candidate -> ref.equals(candidate.asText()));
            if (!member) return null;
            var classification = json.readTree(entry.classification());
            if (!topic.equals(classification.path("topic").asText())
                    || target != null && (!target.topic().equals(topic) || !target.type().equals(entry.type())
                    || !target.domain().equals(classification.path("domain").asText()))) {
                return Outcome.CLASSIFICATION;
            }
            return Outcome.VERIFIED;
        });
    }

    /** 分类失败仅在已授权的精确成员属于指定模块后可见。 */
    public enum Outcome { VERIFIED, CLASSIFICATION }
    public record Target(String type, String topic, String domain) {}
}
