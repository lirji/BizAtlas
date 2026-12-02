package bizatlas.publication;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

/** 知识建设任务复用既有任务表，责任人限定编辑者。 */
@Mapper
interface ContentTaskMapper {
    record TaskRow(long id, String kind, String title, String status, String input, String draftId, String delivery) {}

    List<TaskRow> tasks(@Param("space") long space, @Param("actor") long actor);
    List<TaskRow> batch(@Param("space") long space, @Param("actor") long actor, @Param("batch") String batch);
    TaskRow task(@Param("space") long space, @Param("actor") long actor, @Param("id") long id);
    int create(Map<String, Object> values);
    int finish(@Param("space") long space, @Param("actor") long actor, @Param("id") long id, @Param("draft") String draft);
    int recordDelivery(@Param("space") long space, @Param("actor") long actor, @Param("id") long id,
                       @Param("receipt") String receipt);
}
