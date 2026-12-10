package bizatlas.v2.authority.infrastructure;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import bizatlas.v2.authority.domain.ExactKnowledge;
import bizatlas.v2.authority.infrastructure.ReviewReleaseMapper.GeneratedId;

/** 探索批次的关联和集合只写入知识权威库及指定空间的隐藏清单。 */
@Mapper
interface BatchCompositionMapper {
    Scope scope(@Param("space") long space, @Param("base") long base, @Param("candidate") long candidate,
                @Param("taxonomy") long taxonomy, @Param("channel") String channel);

    List<Reference> cards(@Param("space") long space, @Param("manifest") long manifest);

    int countRelations(@Param("manifest") long manifest);

    Long latestRelation(@Param("space") long space, @Param("stable") String stable);

    int copyRelations(@Param("space") long space, @Param("base") long base, @Param("candidate") long candidate,
                      @Param("replaced") Set<String> replaced);

    int addRelation(@Param("space") long space, @Param("row") Relation row, @Param("generated") GeneratedId generated);

    int includeRelation(@Param("manifest") long manifest, @Param("id") long id, @Param("sha") byte[] sha);

    Long allowedSource(@Param("space") long space, @Param("key") String key);

    int addEvidence(@Param("relation") long relation, @Param("source") long source, @Param("position") int position,
                    @Param("locator") String locator, @Param("stance") String stance);

    List<Reference> relations(@Param("space") long space, @Param("manifest") long manifest);

    int copyCollections(@Param("space") long space, @Param("base") long base, @Param("candidate") long candidate,
                        @Param("replaced") Set<String> replaced);

    List<Reference> legacyPackages(@Param("space") long space, @Param("references") List<ExactKnowledge> references);

    List<Reference> packages(@Param("space") long space, @Param("manifest") long manifest);

    Long latestPackage(@Param("space") long space, @Param("stable") String stable);

    int addCollection(@Param("space") long space, @Param("taxonomy") long taxonomy,
                      @Param("row") Collection row, @Param("generated") GeneratedId generated);

    int includeCollection(@Param("manifest") long manifest, @Param("id") long id);

    int addEntry(@Param("collection") long collection, @Param("row") Member row);

    record Scope(long baseSequence, long sequence, Long seedBase, String taxonomyVersion) {}

    record Reference(long id, String stable, long version) {
        String exact() { return stable + "@" + version; }
    }

    record Relation(String stable, long version, long source, long target, String sourceRef, String targetRef,
                    String type, String state, String level, String reason, String conditions, Boolean primary,
                    String strength, String inherit, String override, LocalDate fromDay, LocalDate untilDay, byte[] sha) {}

    record Collection(String stable, long version, String kind, String title, String payload) {}

    record Member(int position, String key, String kind, String label, Long card, Long relation, Long dependency,
                  String role, String note) {}
}
