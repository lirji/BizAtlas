package bizatlas.v2.authority.application;

import bizatlas.v2.authority.domain.ExactKnowledge;
import bizatlas.v2.authority.domain.IdentitySubject;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/** 同一权威快照核对验收的精确知识、分类及冻结模块成员，只返回核验结果。 */
@Service
public class VerifyContentTaskDelivery {
    private final VerifyMembership policy;
    private final GovernanceRepository governance;
    private final PublicationReadStore publication;
    private final ReviewReadStore reviews;
    private final ObjectMapper json;

    VerifyContentTaskDelivery(VerifyMembership policy, GovernanceRepository governance, PublicationReadStore publication,
                              ReviewReadStore reviews, ObjectMapper json) {
        this.policy = policy;
        this.governance = governance;
        this.publication = publication;
        this.reviews = reviews;
        this.json = json;
    }

    /** 参考空间沿用管理员资格，团队验收要求同空间与同领域内容责任。 */
    public VerifyMembership.Read<Outcome> verify(IdentitySubject subject, String workspace, ExactKnowledge exact,
                                                 String module, Target target, Draft draft) {
        boolean reference = ExactKnowledge.WORKSPACE.equals(workspace);
        return policy.protect(() -> reference ? governance.administrator(subject) != null
                : governance.contentOwner(subject, workspace, target == null ? null : target.domain()) != null, () -> {
            var entry = publication.entry(workspace, exact, ExactKnowledge.CHANNEL);
            if (entry == null) return null;
            var classification = json.readTree(entry.classification());
            if (!reference && governance.contentOwner(subject, workspace, classification.path("domain").asText("")) == null) {
                return null;
            }
            String topic = module.split("\\.", 3)[1];
            var catalog = publication.topic(workspace, exact.sequence(), topic);
            if (catalog == null) return null;
            String ref = exact.knowledgeId() + "@" + exact.version();
            boolean member = json.readTree(catalog).path("moduleGroups").valueStream()
                    .flatMap(group -> group.path("modules").valueStream()).filter(item -> module.equals(item.path("key").asText()))
                    .flatMap(item -> item.path("refs").valueStream()).anyMatch(candidate -> ref.equals(candidate.asText()));
            if (!member) return null;
            if (!reference && draft != null && !reviews.issuedDraft(workspace, exact, draft.id(), draft.revision())) return null;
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
    public record Draft(String id, long revision) {}
}
