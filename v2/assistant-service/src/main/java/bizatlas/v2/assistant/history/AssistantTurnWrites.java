package bizatlas.v2.assistant.history;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import bizatlas.v2.assistant.history.AssistantHistoryReads.OwnerProof;
import bizatlas.v2.assistant.history.AssistantHistoryReads.Rejected;
import bizatlas.v2.assistant.history.AssistantHistoryReads.Turn;
import bizatlas.v2.assistant.history.AssistantHistorySql.TurnRow;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 会话事务先领取生成执行权，模型等待时释放数据库锁，最终用执行权提交唯一回合。 */
public final class AssistantTurnWrites {
    private final AssistantHistorySql history;
    private final AssistantHistoryReads authority;
    private final TransactionTemplate transaction;
    private final ObjectMapper json;

    AssistantTurnWrites(AssistantHistorySql history, AssistantHistoryReads authority, PlatformTransactionManager manager, ObjectMapper json) {
        this.history = history;
        this.authority = authority;
        this.json = json;
        transaction = new TransactionTemplate(manager);
        transaction.setTimeout(5);
    }

    /** 同键已完成直接回读，进行中或异参重放保持原执行权。 */
    public Reservation reserve(String session, String turn, long sequence, String question, boolean followUp, String modelSelection,
                               String workMode, String token)
            throws IOException, InterruptedException {
        var owner = authority.owner(token);
        byte[] sha = requestDigest(sequence, question, followUp, modelSelection, workMode);
        return Objects.requireNonNull(transaction.execute(status -> {
            var row = history.lockSession(owner.owner(), session);
            if (row == null) {
                throw new Rejected(404);
            }
            var request = history.request(session, turn);
            if (request != null) {
                if (!MessageDigest.isEqual(sha, request.inputSha())) {
                    throw new Rejected(409);
                }
                if (State.SAVED.code.equals(request.state())) {
                    return new Reservation(owner, session, turn, null, List.of());
                }
                if (State.CANCELLED.code.equals(request.state()) || request.leaseLive()) {
                    throw new Rejected(409);
                }
            }
            if (row.archived() || history.turn(owner.owner(), session, turn) != null) {
                throw new Rejected(409);
            }
            String lease = UUID.randomUUID().toString();
            history.reserve(session, turn, sha, lease);
            List<String> previous = followUp ? List.copyOf(history.earlierQuestions(owner.owner(), session).reversed()) : List.of();
            return new Reservation(owner, session, turn, lease, previous);
        }));
    }

    /** 模型前再次确认所有人和当前策略修订，归属已变时释放执行权。 */
    public void verifyOwner(Reservation pending, String token) throws IOException, InterruptedException {
        if (!pending.owner().equals(authority.owner(token))) {
            throw new Rejected(409);
        }
    }

    /** 归档或过期后，旧执行者无法提交。回合与请求终态同一事务落库。 */
    public Turn complete(Reservation pending, String question, JsonNode answer, long millis, Jwt caller)
            throws IOException, InterruptedException {
        verifyOwner(pending, caller.getTokenValue());
        transaction.executeWithoutResult(status -> {
            var row = history.lockSession(pending.owner().owner(), pending.sessionId());
            if (row == null || row.archived()
                    || history.finish(pending.sessionId(), pending.turnId(), pending.lease(), State.SAVED.code) != 1) {
                throw new Rejected(409);
            }
            history.saveTurn(pending.sessionId(), new TurnRow(pending.turnId(), question,
                    json.writeValueAsString(answer), "V2", millis));
            history.touch(pending.owner().owner(), pending.sessionId());
        });
        return replay(pending, caller);
    }

    /** 回执取决于当前用途和证据权限，已完成请求无需再次调用模型。 */
    public Turn replay(Reservation pending, Jwt caller) throws IOException, InterruptedException {
        return authority.replay(pending.sessionId(), pending.turnId(), caller);
    }

    /** 只结束当前尚有执行权的尝试，其他执行者和已保存回执保持安全。 */
    public void fail(Reservation pending) {
        transaction.executeWithoutResult(status -> history.finish(pending.sessionId(), pending.turnId(), pending.lease(), State.FAILED.code));
    }

    /** 停止与提交使用同一会话行锁。取胜的一方决定终态，停止回执可以安全重放。 */
    public Cancellation cancel(String session, String turn, String token) throws IOException, InterruptedException {
        var owner = authority.owner(token);
        return Objects.requireNonNull(transaction.execute(status -> {
            if (history.lockSession(owner.owner(), session) == null) throw new Rejected(404);
            var request = history.request(session, turn);
            if (request == null) throw new Rejected(404);
            if (State.SAVED.code.equals(request.state())) return new Cancellation(false, null);
            if (State.CANCELLED.code.equals(request.state())) return new Cancellation(true, null);
            if (history.cancel(session, turn, State.CANCELLED.code) != 1) throw new Rejected(409);
            return new Cancellation(true, request.leaseToken());
        }));
    }

    /** 保留历史缺省回合的指纹；显式选择放在仅数字发行之前，避免与任意业务问题相撞。 */
    static byte[] requestDigest(long sequence, String question, boolean followUp, String modelSelection, String workMode) {
        String original = sequence + "\n" + followUp + "\n" + question;
        return digest(modelSelection.equals("auto") && workMode.equals("question") ? original
                : "model:" + modelSelection + "\nwork:" + workMode + "\n" + original);
    }

    private static byte[] digest(String input) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException invalidRuntime) {
            throw new IllegalStateException(invalidRuntime);
        }
    }

    public record Reservation(OwnerProof owner, String sessionId, String turnId, String lease, List<String> previousQuestions) {
        public boolean saved() { return lease == null; }
    }

    public record Cancellation(boolean stopped, String lease) {}

    private enum State {
        SAVED("SAVED"), FAILED("FAILED"), CANCELLED("CANCELLED");
        private final String code;
        State(String code) { this.code = code; }
    }
}
