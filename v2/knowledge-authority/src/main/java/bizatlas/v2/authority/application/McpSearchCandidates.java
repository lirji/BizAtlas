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
            if (!hasSelection(sequence, topic)) return null;
            return exact(sequence, topic, selected).stream().map(McpSearchCandidates::item).toList();
        });
    }

    /** 调用方在原用户的披露事务内验证发行及冻结目录。 */
    boolean hasSelection(long sequence, String topic) {
        if (!membership.hasRelease(sequence)) return false;
        if (topic != null && publications.topic(sequence, topic) == null) {
            throw new ValidationException(McpCatalogErrorCode.UNKNOWN_SEARCH_TOPIC);
        }
        return true;
    }

    /** 两类搜索共享清单成员、专题和撤回判断，分批查询避免大元组拖长权威事务。 */
    List<McpSearchCandidateStore.Card> exact(long sequence, String topic, List<ExactKnowledge> selected) {
        var rows = new ArrayList<McpSearchCandidateStore.Card>();
        for (int offset = 0; offset < selected.size(); offset += SQL_BATCH) {
            var batch = selected.subList(offset, Math.min(selected.size(), offset + SQL_BATCH));
            rows.addAll(candidates.verify(sequence, topic, batch));
        }
        return rows;
    }

    static Item item(McpSearchCandidateStore.Card row) {
        return new Item(new ReadMcpCatalog.Ref(row.id(), row.version()), row.type(), row.title(), row.summary());
    }

    public record Item(ReadMcpCatalog.Ref ref, String type, String title, String summary) {}
}
