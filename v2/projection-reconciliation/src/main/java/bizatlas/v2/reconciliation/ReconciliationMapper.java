package bizatlas.v2.reconciliation;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 隔离库中的对账、可靠投递和消费回执。 */
@Mapper
interface ReconciliationMapper {
    void create(@Param("request") ReconciliationRequest request);
    ReconciliationRequest lockRequest(@Param("id") String id);
    ReconciliationRequest findRequest(@Param("id") String id);
    void createOutbox(@Param("id") String id, @Param("type") String type);
    String nextOutbox(@Param("maxAttempts") int maxAttempts);
    int claim(@Param("id") String id, @Param("token") String token);
    int published(@Param("id") String id, @Param("token") String token);
    int retry(@Param("id") String id, @Param("token") String token);
    boolean received(@Param("id") String id);
    void saveReceipt(@Param("id") String id, @Param("indexed") int indexed, @Param("matched") int matched);
    void receive(@Param("id") String id, @Param("type") String type);
}
