package bizatlas.v2.authority.application;

import java.util.List;

import bizatlas.v2.authority.domain.ExactKnowledge;

/** 知识权威持有正式的发行成员关系，生产端无需读取权威的内部数值主键。 */
public interface IssuedDraftBaseStore {
    /** 仅回执输入中仍属可使用的作者探索发行版本。 */
    List<Member> available(long workspaceId, List<ExactKnowledge> candidates);

    record Member(long sequence, String knowledgeId, long version, String type) {}
}
