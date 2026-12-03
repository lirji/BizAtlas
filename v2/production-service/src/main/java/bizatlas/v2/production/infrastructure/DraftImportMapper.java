package bizatlas.v2.production.infrastructure;

import java.util.List;


import bizatlas.v2.production.application.DraftImportStore;
import bizatlas.v2.production.application.DraftReadStore;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 导入回执的 SQL 与草稿属于同一 Production 数据源。 */
@Mapper
interface DraftImportMapper extends DraftImportStore {
    @Override Batch batch(@Param("key") Key key);
    @Override List<Entry> items(@Param("key") Key key);
    @Override Batch byCommand(@Param("scope") DraftReadStore.Scope scope, @Param("command") String command);
    @Override Entry prior(@Param("scope") DraftReadStore.Scope scope, @Param("itemKey") String itemKey);
    @Override boolean existingKnowledge(@Param("scope") DraftReadStore.Scope scope, @Param("stableId") String stableId);
    @Override Entry item(@Param("key") Key key, @Param("position") int position);
    @Override int add(@Param("key") Key key, @Param("entry") Entry entry);
    @Override int freeze(@Param("key") Key key, @Param("command") String command, @Param("selection") byte[] selection,
                         @Param("plan") String plan, @Param("from") String from, @Param("to") String to);
    @Override int save(@Param("key") Key key, @Param("entry") Entry entry, @Param("from") String from, @Param("running") String running);
    @Override int finish(@Param("key") Key key, @Param("from") String from, @Param("to") String to);
}
