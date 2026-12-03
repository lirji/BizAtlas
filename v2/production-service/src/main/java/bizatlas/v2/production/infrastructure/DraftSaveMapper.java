package bizatlas.v2.production.infrastructure;

import bizatlas.v2.production.application.DraftReadStore.Base;
import bizatlas.v2.production.application.DraftReadStore.Image;
import bizatlas.v2.production.application.DraftReadStore.Scope;
import bizatlas.v2.production.application.DraftSaveStore;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 将真实 MySQL 工作稿、发行分类和审计映射到本地演练事务。 */
@Mapper
interface DraftSaveMapper extends DraftSaveStore {
    @Override
    Long visibleBase(@Param("scope") Scope scope, @Param("base") Base base, @Param("type") String type);

    @Override
    boolean exists(@Param("scope") Scope scope, @Param("id") String id);

    @Override
    int create(@Param("scope") Scope scope, @Param("id") String id, @Param("base") Long base,
               @Param("release") Long release, @Param("authority") Base authority, @Param("payload") String payload);

    @Override
    int advance(@Param("scope") Scope scope, @Param("id") String id, @Param("revision") long revision,
                @Param("payload") String payload);

    @Override
    int audit(@Param("scope") Scope scope, @Param("id") String id, @Param("result") String result);

    @Override
    ImageState imageState(@Param("scope") Scope scope, @Param("id") String id, @Param("asset") String asset);

    @Override
    int addImage(@Param("scope") Scope scope, @Param("id") String id, @Param("image") Image image,
                 @Param("digest") byte[] digest, @Param("bytes") byte[] bytes);

    @Override
    int supersedeImage(@Param("scope") Scope scope, @Param("id") String id, @Param("replaced") String replaced,
                       @Param("asset") String asset);

    @Override
    int auditImage(@Param("scope") Scope scope, @Param("id") String id, @Param("asset") String asset,
                   @Param("replaced") String replaced);
}
