package bizatlas.assistant;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/** 助手历史数据始终通过空间和账号的组合条件访问。 */
@Mapper
interface AssistantSessionMapper {
    record Owner(long space, long account, String id) {}
    record Session(String id, String label, boolean archived) {}
    record SavedTurn(String id, String question, String answer, long elapsedMillis) {}

    List<Session> sessions(Owner owner);
    Session session(Owner owner);
    List<SavedTurn> turns(Owner owner);
    List<String> earlier(Owner owner);
    int create(@Param("owner") Owner owner, @Param("label") String label);
    int archive(Owner owner);
    int touch(Owner owner);
    int save(@Param("owner") Owner owner, @Param("turn") SavedTurn turn);
}
