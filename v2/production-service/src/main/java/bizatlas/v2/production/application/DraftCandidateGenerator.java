package bizatlas.v2.production.application;

import java.util.List;
import java.util.Map;

/** 仅提交作者当次确认的材料及固定草稿结构。调用者凭证供内部助手独立验权。 */
public interface DraftCandidateGenerator {
    boolean enabled();

    /** 返回未经核验的编辑候选，权限绑定、陈述级别和持久化由生产用例决定。 */
    Candidate generate(DraftCaller caller, Request request);

    record Request(String title, String type, String material, List<String> fields, boolean externalMaterialAllowed) {}
    record Candidate(String summary, String scope, Map<String, String> fields, String model, String digest) {}
}
