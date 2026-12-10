package bizatlas.v2.catalog;

import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 目录服务自有投影表的只读查询和受控快照装载接口。 */
@Mapper
interface CatalogMapper {
    /** 发行已安装但模块缺失时保留发行行，允许读取层区分尚未安装的发行。 */
    CatalogEntry find(@Param("sequence") int sequence, @Param("moduleKey") String moduleKey);

    /** 按同一发行及摘要召回模块键，SQL 以标题权重和稳定键约束有限候选的顺序。 */
    List<String> candidateKeys(@Param("sequence") int sequence, @Param("digest") String digest,
                               @Param("topic") String topic, @Param("patterns") List<String> patterns,
                               @Param("limit") int limit);

    void claim(@Param("sequence") int sequence, @Param("sourceSha256") String sourceSha256);

    String lockDigest(@Param("sequence") int sequence);

    /** 清理和回放通过同一发行标记收敛，禁止以相同发行编号重新安装。 */
    int retire(@Param("sequence") int sequence, @Param("digest") String digest);

    boolean retired(@Param("sequence") int sequence);

    List<CatalogEntry> modules(@Param("sequence") int sequence);

    int count(@Param("sequence") int sequence);

    void insert(@Param("sequence") int sequence, @Param("module") CatalogSnapshot.Module module);
}
