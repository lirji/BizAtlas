package bizatlas.v2.reconciliation;

import bizatlas.contract.error.SystemException;
import bizatlas.contract.error.ValidationException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 原生探索发行单独核对全文卡片与选择标记，旧目录消息的模块数和位点语义保持独立。 */
@Service
class PublicationChecks {
    private static final long WINDOW = 900;
    private static final int LIMIT = 5;
    private final PublicationMapper mapper;
    private final TransactionTemplate tx;

    PublicationChecks(PublicationMapper mapper, PlatformTransactionManager manager) {
        this.mapper = mapper;
        tx = new TransactionTemplate(manager);
        tx.setTimeout(6);
    }

    PublicationHead current() {
        var head = mapper.head();
        if (head == null) throw new ValidationException(TaskErrorCode.SCHEDULED_INPUT_INVALID);
        return head;
    }

    /** 清单及事件纳入窗口键，允许同一窗口切版；重复触发不能替换已冻结的摘要。 */
    void schedule(PublicationHead head, Instant now) {
        head.requirePublished();
        long slot = slot(now);
        String id = key("daily:" + slot + ":" + head.manifestId() + ":" + head.eventId() + ":" + head.headEpoch());
        tx.executeWithoutResult(status -> {
            mapper.register(id, slot, head, null);
            if (!head.equals(mapper.frozen(id))) throw new SystemException(TaskErrorCode.SCHEDULED_DIVERGENCE);
        });
    }

    /** 补偿只登记一次当前版本复核，绝不倒填缺失窗口。旧命令在切版后仍能回读原受理结果。 */
    String recheck(Recheck command, Instant now) {
        String id = key("recheck:" + command.commandId());
        return tx.execute(status -> {
            var accepted = mapper.command(id, false);
            if (accepted == null) {
                var head = current();
                head.requirePublished();
                if (!head.eventId().equals(command.eventId()) || command.gapEnd() > slot(now)) {
                    throw new ValidationException(TaskErrorCode.SCHEDULED_INPUT_INVALID);
                }
                mapper.register(id, slot(now), head, command);
                // 并发幂等重试可能在首次快照之后才提交，必须用当前读核对真正获胜的命令。
                accepted = mapper.command(id, true);
            }
            if (!command.equals(accepted)) throw new ValidationException(TaskErrorCode.REPLAY_COMMAND_MISMATCH);
            return id;
        });
    }

    private static String key(String value) {
        return UUID.nameUUIDFromBytes(value.getBytes(StandardCharsets.US_ASCII)).toString();
    }

    private static long slot(Instant now) {
        return Math.floorDiv(now.getEpochSecond(), WINDOW) * WINDOW;
    }

    /** 读取目标只用领取时的持久输入。断线或进程退出后租约到期可重试，旧执行者不得确认新租约。 */
    String runOne(Probe probe) throws IOException, InterruptedException {
        var work = tx.execute(status -> {
            mapper.expire(LIMIT);
            String id = mapper.pending(LIMIT);
            if (id == null) return null;
            if (mapper.claim(id) != 1) throw new SystemException(TaskErrorCode.CLAIM_FAILED);
            return new Work(id, mapper.attempts(id), mapper.frozen(id));
        });
        if (work == null) return "";
        Counts counts = probe.read(work.head());
        var current = current();
        // 只据最新指针解释结果，不拿新版本替换原任务的期望输入。
        String state;
        if (current.manifestId() != work.head().manifestId()) {
            state = "SUPERSEDED";
        } else {
            state = current.samePublication(work.head()) && counts.matches(work.head()) ? "MATCHED" : "DIVERGENT";
        }
        if (mapper.complete(work.id(), work.attempt(), state, counts) != 1) {
            throw new SystemException(TaskErrorCode.LEASE_LOST);
        }
        if ("DIVERGENT".equals(state)) throw new SystemException(TaskErrorCode.SCHEDULED_DIVERGENCE);
        return " 原生复核 " + work.id() + " " + state;
    }

    interface Probe {
        Counts read(PublicationHead head) throws IOException, InterruptedException;
    }

    private record Work(String id, int attempt, PublicationHead head) {}

    record Counts(int indexedCards, boolean markerMatches) {
        boolean matches(PublicationHead head) {
            return markerMatches && indexedCards == head.expectedCards();
        }
    }

    /** 操作人及工单由受控运维入口提供，区间为 UTC 秒半开区间。 */
    record Recheck(String commandId, String eventId, long gapStart, long gapEnd, String actor, String reason) {
        Recheck {
            if (!UUID.fromString(commandId).toString().equals(commandId) || !UUID.fromString(eventId).toString().equals(eventId)
                    || gapStart < 0 || gapEnd <= gapStart || gapStart % WINDOW != 0 || gapEnd % WINDOW != 0
                    || actor.isBlank() || actor.length() > 80 || actor.codePoints().anyMatch(Character::isISOControl)
                    || reason.isBlank() || reason.length() > 200 || reason.codePoints().anyMatch(Character::isISOControl)) {
                throw new ValidationException(TaskErrorCode.SCHEDULED_INPUT_INVALID);
            }
        }
    }
}
