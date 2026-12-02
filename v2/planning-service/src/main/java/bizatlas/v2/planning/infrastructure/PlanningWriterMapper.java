package bizatlas.v2.planning.infrastructure;

import java.util.List;
import java.util.Set;

import bizatlas.v2.planning.application.ProjectReadStore.Scope;
import bizatlas.v2.planning.application.ProjectWriteStore;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 规划用例通过 MyBatis XML 持久化项目及不可变快照。 */
@Mapper
interface PlanningWriterMapper extends ProjectWriteStore {
    @Override
    Release release(@Param("scope") Scope scope, @Param("sequence") long sequence);

    @Override
    List<String> readableReferences(@Param("scope") Scope scope, @Param("manifest") long manifest,
                                    @Param("candidates") Set<String> candidates);

    @Override
    Head project(@Param("scope") Scope scope, @Param("key") String key);

    @Override
    Saved replay(@Param("project") long project, @Param("request") String request);

    @Override
    int create(@Param("scope") Scope scope, @Param("key") String key, @Param("title") String title,
               @Param("release") long release);

    @Override
    int advance(@Param("scope") Scope scope, @Param("project") long project, @Param("revision") int revision);

    @Override
    int append(@Param("project") long project, @Param("revision") int revision, @Param("request") String request,
               @Param("context") String context);
}
