package bizatlas.v2.authority.infrastructure;

import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 批次知识的精确行安装。由权威发行事务调用，SQL 只操作本域数据。 */
@Mapper
interface BatchKnowledgeMapper {
    Long taxonomyId(@Param("version") String version);
    List<Term> terms(@Param("taxonomy") long taxonomy);
    List<TermAlias> aliases(@Param("taxonomy") long taxonomy);
    int insertTaxonomy(@Param("version") String version, @Param("generated") GeneratedId generated);
    int insertTerm(@Param("taxonomy") long taxonomy, @Param("term") TermInput term,
                   @Param("domainId") Long domainId, @Param("generated") GeneratedId generated);
    int insertAlias(@Param("termId") long termId, @Param("normalized") String normalized, @Param("label") String label);
    Source source(@Param("workspace") long workspace, @Param("key") String key);
    int insertSource(@Param("workspace") long workspace, @Param("key") String key, @Param("metadata") String metadata,
                     @Param("generated") GeneratedId generated);
    Item item(@Param("workspace") long workspace, @Param("stableId") String stableId, @Param("version") long version);
    int insertItem(@Param("workspace") long workspace, @Param("stableId") String stableId, @Param("type") String type,
                   @Param("generated") GeneratedId generated);
    int insertCard(@Param("card") CardInput card, @Param("generated") GeneratedId generated);
    int insertFacet(@Param("versionId") long versionId, @Param("termId") long termId, @Param("primary") boolean primary);
    int insertSearch(@Param("versionId") long versionId, @Param("title") String title, @Param("text") String text,
                     @Param("digest") byte[] digest);
    int insertClaim(@Param("claim") ClaimInput claim, @Param("generated") GeneratedId generated);
    int insertEvidence(@Param("claimId") long claimId, @Param("evidence") EvidenceInput evidence);

    record Term(long id, String dimension, String code, String label, String definition, String domain) {}
    record TermAlias(long termId, String normalizedAlias, String label) {}
    record TermInput(String dimension, String code, String label, String definition, String domain, List<String> aliases) {}
    record Source(long id, String metadata, String accessState) {}
    record Item(long id, String type, Long latestVersion, String latestState, Long exactId, String exactState, byte[] exactDigest) {}
    record CardInput(long itemId, long version, long taxonomyId, long authorId, String title, String summary,
                     String scope, String owner, String body, String classification, String applicability,
                     String generation, byte[] digest) {}
    record ClaimInput(long versionId, String key, int position, String kind, String text, String level) {}
    record EvidenceInput(long sourceId, int position, String locator, String stance) {}

    /** MyBatis 将事务内新写入行的内部标识回填给后续外键写入。 */
    final class GeneratedId {
        private long id;

        public long getId() { return id; }
        public void setId(long id) { this.id = id; }
    }
}
