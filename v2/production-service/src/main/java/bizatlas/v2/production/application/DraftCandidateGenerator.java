package bizatlas.v2.production.application;

import java.util.List;
import java.util.Map;

/** 仅接收作者本次授权的资料和固定草稿结构，不接收用户凭证、关联会话或知识库。 */
public interface DraftCandidateGenerator {
    boolean enabled();

    /** 返回未经核验的编辑候选，权限绑定、陈述级别和持久化由生产用例决定。 */
    Candidate generate(Request request);

    record Request(String title, String type, String material, List<String> fields) {}
    record Candidate(String summary, String scope, Map<String, String> fields, String model, String digest) {}
}
