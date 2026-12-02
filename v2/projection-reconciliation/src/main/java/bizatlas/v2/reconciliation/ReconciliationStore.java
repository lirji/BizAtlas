package bizatlas.v2.reconciliation;

import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 统一持有业务事务和消息状态，远端 IO 均发生在数据库事务之外。 */
@Service
class ReconciliationStore {
    private static final int MAX_DISPATCH_ATTEMPTS = 8;
    private final ReconciliationMapper mapper;
    private final TransactionTemplate transaction;

    ReconciliationStore(ReconciliationMapper mapper, PlatformTransactionManager manager) {
        this.mapper = mapper;
        transaction = new TransactionTemplate(manager);
        transaction.setTimeout(6);
    }

    /** 同一请求的精确输入不可改写。业务意图和待投递记录一并提交。 */
    void enqueue(ReconciliationRequest request) {
        transaction.executeWithoutResult(status -> {
            mapper.create(request);
            verify(request, mapper.lockRequest(request.requestId()));
            mapper.createOutbox(request.requestId(), ReconciliationRequest.EVENT_TYPE);
        });
    }

    /** 锁仅持续到领取记录提交，过期后其他进程可以恢复投递。 */
    Claimed claim() {
        return transaction.execute(status -> {
            var id = mapper.nextOutbox(MAX_DISPATCH_ATTEMPTS);
            if (id == null) {
                return null;
            }
            var token = UUID.randomUUID().toString();
            if (mapper.claim(id, token) != 1) {
                throw new IllegalStateException("参考目录事件领取失败");
            }
            return new Claimed(id, token);
        });
    }

    ReconciliationRequest request(Claimed claimed) {
        return mapper.findRequest(claimed.requestId());
    }

    void confirm(Claimed claimed) {
        if (mapper.published(claimed.requestId(), claimed.token()) != 1) {
            throw new IllegalStateException("参考目录事件已失去投递租约");
        }
    }

    void postpone(Claimed claimed) {
        mapper.retry(claimed.requestId(), claimed.token());
    }

    /** 到达消息必须与该数据库中的请求一致，已入账的事件直接提交消费位点。 */
    boolean shouldReconcile(ReconciliationRequest request) {
        verify(request, mapper.findRequest(request.requestId()));
        return !mapper.received(request.requestId());
    }

    /** 用同一行锁序列化重复消费，业务回执与 Inbox 在一个事务提交。 */
    void complete(ReconciliationRequest request, ProjectionCounts counts) {
        transaction.executeWithoutResult(status -> {
            verify(request, mapper.lockRequest(request.requestId()));
            if (!mapper.received(request.requestId())) {
                mapper.saveReceipt(request.requestId(), counts.total(), counts.matching());
                mapper.receive(request.requestId(), ReconciliationRequest.EVENT_TYPE);
            }
        });
    }

    private static void verify(ReconciliationRequest event, ReconciliationRequest stored) {
        if (!event.equals(stored)) {
            throw new IllegalArgumentException("对账请求标识与已登记的精确来源冲突");
        }
    }

    record Claimed(String requestId, String token) {}
    record ProjectionCounts(int total, int matching) {}
}
