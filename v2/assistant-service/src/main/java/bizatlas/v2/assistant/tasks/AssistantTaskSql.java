package bizatlas.v2.assistant.tasks;

import java.time.LocalDateTime;
import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import bizatlas.v2.assistant.history.AssistantHistoryReads.TaskOwner;

/** 任务的每次读取和状态更新都限制到当前权威本人。 */
@Mapper
interface AssistantTaskSql {
    Row find(@Param("owner") TaskOwner owner, @Param("id") String id);
    Row lock(@Param("owner") TaskOwner owner, @Param("id") String id);
    void create(@Param("owner") TaskOwner owner, @Param("id") String id, @Param("plan") AssistantTasks.Plan plan,
                @Param("lifetimeHours") int lifetimeHours);
    int claim(@Param("owner") TaskOwner owner, @Param("row") Row row, @Param("leaseSeconds") int leaseSeconds);
    int control(@Param("owner") TaskOwner owner, @Param("row") Row row, @Param("status") String status,
                @Param("mustBeLive") boolean mustBeLive);
    int finish(@Param("owner") TaskOwner owner, @Param("row") Row row, @Param("status") String status,
               @Param("nextStep") int nextStep, @Param("attempts") int attempts,
               @Param("failure") String failure);
    void saveReceipt(@Param("owner") TaskOwner owner, @Param("row") Row row, @Param("count") int count,
                     @Param("fingerprint") String fingerprint);
    List<ReceiptRow> receipts(@Param("owner") TaskOwner owner, @Param("id") String id);

    record Row(String id, long releaseSequence, String sourceRef, String targetRef,
               long revision, String status, int nextStep, int attempts, String failureCode,
               boolean leaseLive, boolean expired) {}
    record ReceiptRow(int stepIndex, int resultCount, long policyEpoch, String pathFingerprint, LocalDateTime recordedAt) {}
}
