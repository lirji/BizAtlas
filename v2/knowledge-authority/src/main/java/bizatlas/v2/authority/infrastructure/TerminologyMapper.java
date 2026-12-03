package bizatlas.v2.authority.infrastructure;

import java.util.List;

import bizatlas.v2.authority.application.TerminologyStore;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 术语页和搜索命中共用一次发行词表查询与一次引用查询。 */
@Mapper
interface TerminologyMapper extends TerminologyStore {
    @Override
    List<TermRow> terms(@Param("sequence") long sequence, @Param("code") String code);

    @Override
    List<Knowledge> related(@Param("sequence") long sequence, @Param("ids") List<String> ids);
}
