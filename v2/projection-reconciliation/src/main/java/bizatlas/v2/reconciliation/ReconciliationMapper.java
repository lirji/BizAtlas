package bizatlas.v2.reconciliation;

import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 隔离库中的对账、可靠投递和消费回执。 */
@Mapper
interface ReconciliationMapper {
    void create(@Param("request") ReconciliationRequest request);
    ReconciliationRequest lockRequest(@Param("id") String id);
    ReconciliationRequest findRequest(@Param("id") String id);
    void createOutbox(@Param("id") String id, @Param("type") String type);
    List<String> expired(@Param("maxAttempts") int maxAttempts, @Param("shard") ReconciliationStore.DispatchShard shard);
    void failExpired(@Param("ids") List<String> ids, @Param("failureCode") String failureCode);
    String nextOutbox(@Param("maxAttempts") int maxAttempts, @Param("shard") ReconciliationStore.DispatchShard shard);
    int claim(@Param("id") String id, @Param("token") String token);
    int published(@Param("id") String id, @Param("token") String token);
    void retry(@Param("id") String id, @Param("token") String token, @Param("maxAttempts") int maxAttempts,
               @Param("failureCode") String failureCode);
    ReconciliationStore.Delivery delivery(@Param("id") String id);
    String controlState(@Param("id") String id);
    int control(@Param("id") String id, @Param("prior") String prior, @Param("result") String result);
    ReconciliationStore.Control findControl(@Param("id") String id, @Param("command") String command);
    void recordControl(@Param("id") String id, @Param("command") String command, @Param("action") String action,
                       @Param("prior") String prior, @Param("result") String result, @Param("reason") String reason);
    ReconciliationStore.Replay findReplay(@Param("id") String id, @Param("command") String command);
    int requeue(@Param("id") String id);
    void recordReplay(@Param("id") String id, @Param("command") String command, @Param("generation") long generation,
                      @Param("failureCode") String failureCode, @Param("reason") String reason);
    boolean received(@Param("id") String id);
    void saveReceipt(@Param("id") String id, @Param("indexed") int indexed, @Param("matched") int matched);
    void receive(@Param("id") String id, @Param("type") String type);
    void deadLetter(@Param("letter") DeadLetter letter);
    List<DeadLetter> failures();
}
