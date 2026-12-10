package bizatlas.v2.authority.infrastructure;

import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import bizatlas.v2.authority.application.BatchDeliveryStore.Prepared;
import bizatlas.v2.authority.domain.IdentitySubject;
import bizatlas.v2.contracts.ExplorationBatchEvent;

/** 读写权威批次出箱与组件回执，领取及确认均使用数据库时钟。 */
@Mapper
interface BatchDeliveryMapper {
    boolean authorizedWorker(@Param("identity") IdentitySubject identity, @Param("login") String login);

    Prepared prepared(long batchId);

    List<Proof> proofs(String eventId);

    List<Delivery> progress(long batchId);

    List<String> confirmedComponents(String eventId);

    int insertEvent(@Param("event") ExplorationBatchEvent event, @Param("preparedId") String preparedId);

    int reserve(@Param("event") ExplorationBatchEvent event);

    int replacePreparation(@Param("event") ExplorationBatchEvent event, @Param("previousId") String previousId);

    int insertInput(@Param("eventId") String eventId, @Param("component") String component,
                    @Param("count") int count, @Param("sha") byte[] sha, @Param("payload") byte[] payload);

    ExplorationBatchEvent findEvent(String eventId);

    String lockStage(long batchId);

    String latestType(long batchId);

    Artifact artifact(@Param("eventId") String eventId, @Param("component") String component);

    int confirm(@Param("event") ExplorationBatchEvent event, @Param("client") String client,
                @Param("component") String component, @Param("artifact") Artifact artifact);

    String claimable();

    int claim(@Param("eventId") String eventId, @Param("lease") String lease);

    int sent(@Param("eventId") String eventId, @Param("lease") String lease, @Param("brokerId") String brokerId);

    int retry(@Param("eventId") String eventId, @Param("lease") String lease);

    int compensateOnce();

    String lockExhausted(@Param("batchId") long batchId, @Param("eventId") String eventId);

    int requeue(String eventId);

    record Proof(String component, int rowCount, String sha256) {}
    record Artifact(int rowCount, byte[] inputSha, byte[] payload) {}
    record Delivery(String type, String eventId, long policyEpoch, boolean brokerConfirmed, int attempts) {}
}
