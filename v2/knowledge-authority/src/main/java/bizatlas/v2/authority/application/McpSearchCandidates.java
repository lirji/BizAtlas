package bizatlas.v2.authority.application;

import java.util.ArrayList;
import java.util.List;

import bizatlas.contract.error.ValidationException;
import bizatlas.v2.authority.domain.ExactKnowledge;
import bizatlas.v2.authority.domain.IdentitySubject;
import bizatlas.v2.authority.domain.McpCatalogErrorCode;
import org.springframework.stereotype.Service;

/** 在同一策略快照确认搜索候选的精确成员、专题标签和可公开摘要。 */
@Service
public class McpSearchCandidates {
    public static final int MAX_REFERENCES = 4096;
    private static final int SQL_BATCH = 256;
    private final VerifyMembership policy;
    private final MembershipRepository membership;
    private final PublicationReadStore publications;
    private final McpSearchCandidateStore candidates;

    McpSearchCandidates(VerifyMembership policy, MembershipRepository membership, PublicationReadStore publications,
                        McpSearchCandidateStore candidates) {
        this.policy = policy;
        this.membership = membership;
        this.publications = publications;
        this.candidates = candidates;
    }

    /** 专题以冻结目录校验，正文检索使用 Search 的候选顺序，权威只核验披露范围。 */
    public VerifyMembership.Read<List<Item>> verify(IdentitySubject subject, long sequence, String topic, List<ExactKnowledge> selected) {
        return policy.protect(subject, () -> {
            if (!membership.hasRelease(sequence)) return null;
            if (topic != null && publications.topic(sequence, topic) == null) {
                throw new ValidationException(McpCatalogErrorCode.UNKNOWN_SEARCH_TOPIC);
            }
            var items = new ArrayList<Item>();
            for (int offset = 0; offset < selected.size(); offset += SQL_BATCH) {
                var batch = selected.subList(offset, Math.min(selected.size(), offset + SQL_BATCH));
                candidates.verify(sequence, topic, batch).forEach(item -> items.add(
                        new Item(new ReadMcpCatalog.Ref(item.id(), item.version()), item.type(), item.title(), item.summary())));
            }
            return List.copyOf(items);
        });
    }

    public record Item(ReadMcpCatalog.Ref ref, String type, String title, String summary) {}
}
