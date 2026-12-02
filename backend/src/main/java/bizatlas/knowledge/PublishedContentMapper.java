package bizatlas.knowledge;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

/** 只查已发行对象的补充正文、来源快照及附件，对外仍经知识读取栅栏。 */
@Mapper
interface PublishedContentMapper {
    record Binary(byte[] bytes) {}

    String payload(@Param("space") long space, @Param("vid") long vid);
    List<AtlasRead.PublishedIllustration> assets(@Param("space") long space, @Param("vid") long vid);
    Binary asset(@Param("space") long space, @Param("vid") long vid, @Param("asset") String asset);
    Map<String, Object> origin(@Param("space") long space, @Param("vid") long vid);
}
