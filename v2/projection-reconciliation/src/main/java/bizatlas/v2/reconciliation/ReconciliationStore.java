package bizatlas.v2.reconciliation;

import bizatlas.contract.error.SystemException;

import bizatlas.contract.error.ValidationException;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import bizatlas.v2.contracts.EventSchema;

/** 统一持有业务事务和消息状态，远端 IO 均发生在数据库事务之外。 */
@Service
class ReconciliationStore {
    private static final int MAX_DISPATCH_ATTEMPTS = 8;
    private static final String FAILED = "FAILED";
    private static final String DISPATCH_ERROR = "DISPATCH_ERROR";
    private static final String LEASE_EXPIRED = "LEASE_EXPIRED";
    private static final String ACTIVE = "ACTIVE";
    private static final String PAUSED = "PAUSED";
    private static final String CANCELLED = "CANCELLED";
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
            mapper.createOutbox(request.requestId(), EventSchema.RECONCILIATION.type());
        });
    }

    /** 按当前调度分片领取。锁仅持有至事务提交，扩缩容时仍保护有效租约。 */
    Claimed claim(DispatchShard shard) {
        return transaction.execute(status -> {
            var expired = mapper.expired(MAX_DISPATCH_ATTEMPTS, shard);
            if (!expired.isEmpty()) {
                mapper.failExpired(expired, LEASE_EXPIRED);
            }
            var id = mapper.nextOutbox(MAX_DISPATCH_ATTEMPTS, shard);
            if (id == null) {
                return null;
            }
            var token = UUID.randomUUID().toString();
            if (mapper.claim(id, token) != 1) {
                throw new SystemException(TaskErrorCode.CLAIM_FAILED);
            }
            return new Claimed(id, token);
        });
    }

    ReconciliationRequest request(Claimed claimed) {
        return mapper.findRequest(claimed.requestId());
    }

    void confirm(Claimed claimed) {
        if (mapper.published(claimed.requestId(), claimed.token()) != 1) {
            throw new SystemException(TaskErrorCode.LEASE_LOST);
        }
    }

    void postpone(Claimed claimed) {
        mapper.retry(claimed.requestId(), claimed.token(), MAX_DISPATCH_ATTEMPTS, DISPATCH_ERROR);
    }

    /** 已入账回执优先于投递记录，允许处理发送确认丢失后到达的原事件。 */
    Delivery delivery(String requestId) {
        requireUuid(requestId);
        var current = mapper.delivery(requestId);
        if (current == null) {
            throw new ValidationException(TaskErrorCode.REQUEST_NOT_FOUND);
        }
        return current;
    }

    /** 原业务键保持稳定，操作回执与新投递轮次一并提交。 */
    Replay replay(String requestId, String command, String reason) {
        requireUuid(requestId);
        requireUuid(command);
        requireReason(reason, "补投递");
        return transaction.execute(status -> {
            if (mapper.lockRequest(requestId) == null) {
                throw new ValidationException(TaskErrorCode.REQUEST_NOT_FOUND);
            }
            var previous = mapper.findReplay(requestId, command);
            if (previous != null) {
                if (!previous.reason().equals(reason)) {
                    throw new ValidationException(TaskErrorCode.REPLAY_COMMAND_MISMATCH);
                }
                return previous;
            }
            var current = delivery(requestId);
            if (!FAILED.equals(current.state()) || mapper.requeue(requestId) != 1) {
                throw new SystemException(TaskErrorCode.REPLAY_STATE_INVALID);
            }
            mapper.recordReplay(requestId, command, current.replayGeneration() + 1, current.lastFailureCode(), reason);
            return mapper.findReplay(requestId, command);
        });
    }

    /** 首次发送前允许停止领取或取消，已有投递执行权的请求保留原处理语义。 */
    Control control(String requestId, String command, String actionCode, String reason) {
        requireUuid(requestId);
        requireUuid(command);
        requireReason(reason, "对账控制");
        var action = Action.valueOf(actionCode.toUpperCase(Locale.ROOT));
        return transaction.execute(status -> {
            if (mapper.lockRequest(requestId) == null) {
                throw new ValidationException(TaskErrorCode.REQUEST_NOT_FOUND);
            }
            var previous = mapper.findControl(requestId, command);
            if (previous != null) {
                if (!previous.reason().equals(reason) || !previous.actionCode().equals(action.code)) {
                    throw new ValidationException(TaskErrorCode.CONTROL_COMMAND_MISMATCH);
                }
                return previous;
            }
            String prior = controlState(requestId);
            if (!action.canApply(prior) || mapper.control(requestId, prior, action.next) != 1) {
                throw new SystemException(TaskErrorCode.CONTROL_STATE_INVALID);
            }
            mapper.recordControl(requestId, command, action.code, prior, action.next, reason);
            return mapper.findControl(requestId, command);
        });
    }

    /** 到达消息必须与该数据库中的请求一致，已入账的事件直接提交消费位点。 */
    boolean shouldReconcile(ReconciliationRequest request) {
        verify(request, mapper.findRequest(request.requestId()));
        return ACTIVE.equals(controlState(request.requestId())) && !mapper.received(request.requestId());
    }

    /** 落库后才返回消费者控制流。异常时保留当前批次的 MQ 位点。 */
    void deadLetter(DeadLetter letter) {
        mapper.deadLetter(letter);
    }

    /** 诊断只读返回最近的定位回执。 */
    List<DeadLetter> failures() {
        return mapper.failures();
    }

    /** 用同一行锁序列化重复消费，业务回执与 Inbox 在一个事务提交。 */
    void complete(ReconciliationRequest request, ProjectionCounts counts) {
        transaction.executeWithoutResult(status -> {
            verify(request, mapper.lockRequest(request.requestId()));
            if (ACTIVE.equals(controlState(request.requestId())) && !mapper.received(request.requestId())) {
                mapper.saveReceipt(request.requestId(), counts.total(), counts.matching());
                mapper.receive(request.requestId(), EventSchema.RECONCILIATION.type());
            }
        });
    }

    private String controlState(String id) {
        String state = mapper.controlState(id);
        if (state == null) {
            throw new SystemException(TaskErrorCode.DELIVERY_RECORD_MISSING);
        }
        return state;
    }

    private static void requireReason(String reason, String operation) {
        if (reason == null || reason.isBlank() || reason.codePointCount(0, reason.length()) > 200
                || reason.codePoints().anyMatch(Character::isISOControl)) {
            throw new ValidationException(TaskErrorCode.CONTROL_REASON_INVALID, TaskErrorCode.CONTROL_REASON_INVALID.format(operation));
        }
    }

    private static void verify(ReconciliationRequest event, ReconciliationRequest stored) {
        if (!event.equals(stored)) {
            throw new RequestMismatch();
        }
    }

    private static void requireUuid(String id) {
        if (id == null || !UUID.fromString(id).toString().equals(id)) {
            throw new ValidationException(TaskErrorCode.UUID_INVALID);
        }
    }

    /** 令牌将确认约束到这次领取，避免过期执行器写回新一轮结果。 */
    record Claimed(String requestId, String token) {}

    /** 调度中心提供本轮位置及总数，命令行与单执行器均覆盖全部待办。 */
    record DispatchShard(int index, int total) {
        static final DispatchShard ALL = new DispatchShard(0, 1);

        DispatchShard {
            if (index < 0 || index >= total) {
                throw new ValidationException(TaskErrorCode.DISPATCH_SHARD_INVALID);
            }
        }
    }

    record ProjectionCounts(int total, int matching) {}
    record Delivery(String requestId, String state, long attemptCount, long totalAttempts, long replayGeneration,
                    String lastFailureCode, LocalDateTime availableAt, LocalDateTime publishedAt,
                    LocalDateTime failedAt, LocalDateTime completedAt) {}
    record Replay(String requestId, String commandId, long replayGeneration, String previousFailureCode,
                  String reason, LocalDateTime replayedAt) {}
    record Control(String requestId, String commandId, String actionCode, String priorState, String resultingState,
                   String reason, LocalDateTime controlledAt) {}

    private enum Action {
        PAUSE("PAUSE", PAUSED), RESUME("RESUME", ACTIVE), CANCEL("CANCEL", CANCELLED);

        private final String code;
        private final String next;

        Action(String code, String next) {
            this.code = code;
            this.next = next;
        }

        private boolean canApply(String state) {
            return switch (this) {
                case PAUSE -> ACTIVE.equals(state);
                case RESUME -> PAUSED.equals(state);
                case CANCEL -> ACTIVE.equals(state) || PAUSED.equals(state);
            };
        }
    }

    static final class RequestMismatch extends IllegalArgumentException {
        RequestMismatch() {
            super("对账请求标识与已登记的精确来源冲突");
        }
    }
}
