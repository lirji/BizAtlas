package bizatlas.v2.catalog;

import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 目录服务自有投影表的只读查询和受控快照装载接口。 */
@Mapper
interface CatalogMapper {
    CatalogEntry find(@Param("sequence") int sequence, @Param("moduleKey") String moduleKey);

    List<String> candidateKeys(@Param("sequence") int sequence, @Param("digest") String digest,
                               @Param("topic") String topic, @Param("patterns") List<String> patterns,
                               @Param("limit") int limit);

    void claim(@Param("sequence") int sequence, @Param("sourceSha256") String sourceSha256);

    String lockDigest(@Param("sequence") int sequence);

    int count(@Param("sequence") int sequence);

    void insert(@Param("sequence") int sequence, @Param("module") CatalogSnapshot.Module module);
}
