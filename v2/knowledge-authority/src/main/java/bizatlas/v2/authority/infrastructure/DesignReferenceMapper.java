package bizatlas.v2.authority.infrastructure;

import java.util.List;

import bizatlas.v2.authority.application.DesignReferenceStore;
import bizatlas.v2.authority.application.ReadDesignReference;
import bizatlas.v2.authority.domain.ExactKnowledge;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** MyBatis 只执行发行及目录的固定参数化查询。 */
@Mapper
interface DesignReferenceMapper extends DesignReferenceStore {
    Snapshot release(@Param("channel") String channel, @Param("sequence") Long sequence);
    long total(@Param("manifest") long manifest, @Param("formal") boolean formal,
               @Param("filter") ReadDesignReference.Filter filter);
    List<Card> browse(@Param("manifest") long manifest, @Param("formal") boolean formal,
                      @Param("filter") ReadDesignReference.Filter filter, @Param("limit") int limit);
    List<Domain> domains(@Param("taxonomy") long taxonomy);
    List<ModuleRow> modules(@Param("manifest") long manifest, @Param("formal") boolean formal,
                            @Param("selected") String selected);
    List<MenuRow> menus(@Param("manifest") long manifest, @Param("formal") boolean formal, @Param("module") String module);
    List<Card> references(@Param("manifest") long manifest, @Param("formal") boolean formal,
                          @Param("exact") List<ExactKnowledge> exact);
}
