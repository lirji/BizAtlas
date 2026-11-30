package bizatlas;

import java.util.*;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 读取端只通过绑定参数的 Mapper XML 访问已发行知识和实时权限。 */
@Mapper
interface AtlasMapper {
    Map<String, Object> account(String login);
    List<Map<String, Object>> workspaces(String login);
    Long epoch();
    Long currentEpoch();
    Long lockEpoch();
    int advanceEpoch();
    int revokeReader(@Param("space") String space, @Param("reader") String reader);
    int auditRevocation(@Param("space") String space, @Param("actor") String actor, @Param("reader") String reader);
    boolean isAdministrator(@Param("space") String space, @Param("actor") String actor);
    Map<String, Object> release(@Param("space") long space, @Param("channel") String channel, @Param("sequence") Long sequence);
    List<Map<String, Object>> cards(@Param("manifest") long manifest, @Param("space") long space,
                                    @Param("channel") String channel, @Param("query") String query);
    List<Map<String, Object>> edges(@Param("manifest") long manifest, @Param("space") long space, @Param("channel") String channel);
    List<Map<String, Object>> versions(@Param("space") long space, @Param("channel") String channel, @Param("id") String id);
    List<Map<String, Object>> facets(@Param("manifest") long manifest);
    List<Map<String, Object>> claims(@Param("version") long version);
    List<Map<String, Object>> evidence(@Param("version") long version);
    List<Map<String, Object>> terms(@Param("taxonomy") long taxonomy);
    List<Map<String, Object>> aliases(@Param("taxonomy") long taxonomy);
    String design(@Param("manifest") long manifest, @Param("space") long space);
    String catalog(@Param("manifest") long manifest, @Param("space") long space);
    boolean researchRelease(@Param("manifest") long manifest, @Param("space") long space);
    String researchPack(@Param("space") long space, @Param("key") String key, @Param("version") long version);
    List<Map<String, Object>> exportDependencies(@Param("manifest") long manifest, @Param("space") long space);
    List<Map<String, Object>> exportEvidence(@Param("space") long space, @Param("cards") Set<Long> cards,
                                             @Param("relations") Set<Long> relations);
}
