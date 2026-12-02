package bizatlas.planning;

import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 项目和历史修订的专属读写，查询以空间和所有者限定。 */
@Mapper
interface ProjectPlanMapper {
    record Scope(long workspace, long owner) {}
    record Project(long id, String key, String title, long release, int revision) {}
    record Snapshot(int revision, String data) {}

    List<Project> list(@Param("scope") Scope scope, @Param("limit") int limit);
    Project project(@Param("scope") Scope scope, @Param("key") String key);
    Snapshot snapshot(@Param("project") long project, @Param("revision") int revision);
    Snapshot replay(@Param("project") long project, @Param("request") String request);
    int create(@Param("scope") Scope scope, @Param("key") String key, @Param("title") String title, @Param("release") long release);
    int append(@Param("project") long project, @Param("revision") int revision,
               @Param("request") String request, @Param("data") String data);
    int advance(@Param("scope") Scope scope, @Param("project") long project, @Param("revision") int revision);
}
