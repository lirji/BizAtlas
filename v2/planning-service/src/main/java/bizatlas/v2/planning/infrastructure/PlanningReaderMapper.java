package bizatlas.v2.planning.infrastructure;

import java.util.List;

import bizatlas.v2.planning.application.ProjectReadStore;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.springframework.stereotype.Repository;

/** 在明确的只读副本执行规划 Mapper，未引入跨服务写表。 */
@Mapper
@Repository
interface PlanningReaderMapper extends ProjectReadStore {
    @Override
    Scope resolve(@Param("issuer") byte[] issuer, @Param("subject") byte[] subject, @Param("workspace") String workspace);

    @Override
    List<Project> projects(@Param("scope") Scope scope);

    @Override
    Revision revision(@Param("scope") Scope scope, @Param("key") String key, @Param("revision") int revision);
}
