package bizatlas.v2.production.infrastructure;

import java.util.List;

import bizatlas.v2.production.application.DraftReadStore;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 以 V1 兼容的列和权限规则实现当前影子读取端口。 */
@Mapper
interface DraftReaderMapper extends DraftReadStore {
    @Override
    Scope resolve(@Param("issuer") byte[] issuer, @Param("subject") byte[] subject,
                  @Param("workspace") String workspace, @Param("liveAccess") boolean liveAccess);

    @Override
    String classificationCatalog(@Param("scope") Scope scope);

    @Override
    List<Draft> drafts(@Param("scope") Scope scope);

    @Override
    Draft draft(@Param("scope") Scope scope, @Param("id") String id);

    @Override
    List<Image> images(@Param("scope") Scope scope, @Param("id") String id);

    @Override
    Binary image(@Param("scope") Scope scope, @Param("id") String id, @Param("asset") String asset);
}
