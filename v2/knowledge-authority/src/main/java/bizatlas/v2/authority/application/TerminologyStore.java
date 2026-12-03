package bizatlas.v2.authority.application;

import java.util.List;

/** 术语与别名来自发行固定的词表，参考链接只返回仍在精确发行中的知识。 */
public interface TerminologyStore {
    List<TermRow> terms(long sequence, String code);
    List<Knowledge> related(long sequence, List<String> ids);

    record TermRow(String code, String domain, String domainTitle, String label, String definition, String displayAlias) {}
    record Knowledge(String id, long version, String title) {}
}
