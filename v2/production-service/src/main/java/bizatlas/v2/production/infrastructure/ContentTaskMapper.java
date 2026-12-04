package bizatlas.v2.production.infrastructure;

import java.util.List;

import bizatlas.v2.production.application.ContentTaskStore;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 复用内容任务和关键操作审计的既有表结构。 */
@Mapper
interface ContentTaskMapper extends ContentTaskStore {
    @Override List<Row> latest(@Param("scope") TaskScope scope);
    @Override Row task(@Param("scope") TaskScope scope, @Param("id") long id);
    @Override List<Row> batch(@Param("scope") TaskScope scope, @Param("batch") String batch);
    @Override int change(@Param("scope") TaskScope scope, @Param("next") Row next, @Param("expected") long expected);
    @Override CommandReceipt command(@Param("scope") TaskScope scope, @Param("action") String action,
                                     @Param("command") String command);
    @Override int audit(@Param("scope") TaskScope scope, @Param("action") String action,
                        @Param("command") String command, @Param("digest") byte[] digest, @Param("target") String target,
                        @Param("result") String result, @Param("details") String details);
    @Override List<History> history(@Param("scope") TaskScope scope, @Param("target") String target);
}
