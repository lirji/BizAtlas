package bizatlas.v2.assistant.history;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import bizatlas.v2.assistant.LocalBusinessAnswer;
import bizatlas.v2.assistant.history.AssistantHistoryReads.OwnerProof;
import bizatlas.v2.assistant.history.AssistantHistoryReads.Rejected;
import bizatlas.v2.assistant.history.AssistantHistoryReads.Turn;
import bizatlas.v2.assistant.history.AssistantHistorySql.TurnRow;
import bizatlas.v2.assistant.history.AssistantHistorySql.MemoryRow;
import bizatlas.v2.assistant.history.AssistantPersonalMemory.Reference;
import bizatlas.v2.assistant.history.SessionContextBuilder.Context;
import bizatlas.v2.assistant.history.SessionContextBuilder.Source;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** 会话事务先领取生成执行权，模型等待时释放数据库锁，最终用执行权提交唯一回合。 */
public final class AssistantTurnWrites {
    private final AssistantHistorySql history;
    private final AssistantHistoryReads authority;
    private final AssistantPersonalMemory memory;
    private final AssistantAutomaticMemory automatic;
    private final TransactionTemplate transaction;
    private final ObjectMapper json;

    AssistantTurnWrites(AssistantHistorySql history, AssistantHistoryReads authority, AssistantPersonalMemory memory,
                        AssistantAutomaticMemory automatic, PlatformTransactionManager manager, ObjectMapper json) {
        this.history = history;
        this.authority = authority;
        this.memory = memory;
        this.automatic = automatic;
        this.json = json;
        transaction = new TransactionTemplate(manager);
        transaction.setTimeout(5);
    }

    /** 同键已完成直接回读，进行中或异参重放保持原执行权。 */
    public Reservation reserve(String session, String turn, long sequence, String question, boolean followUp, String modelSelection,
                               String workMode, Reference personal, String projectReference, String knowledgeReference, String token)
            throws IOException, InterruptedException {
        var owner = authority.owner(token);
        byte[] sha = requestDigest(sequence, question, followUp, modelSelection, workMode, personal, projectReference, knowledgeReference);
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
                    return new Reservation(owner, session, turn, null, List.of(), Context.empty(), 0, personal, false);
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
            var memory = history.memory(owner.owner(), session);
            // 有设置的会话始终遵守当前世代。停用或清空后，即使旧客户端继续设 followUp，也不能回读旧问题。
            // 个人候选声明只经独立确认后再用，避免删除后从原会话历史重新装入窗口。
            List<String> previous = followUp && memory == null
                    ? history.earlierQuestions(owner.owner(), session).reversed().stream()
                        .filter(text -> !AssistantMemoryLanguage.privateDeclaration(text)).toList() : List.of();
            var context = followUp && memory != null && memory.enabled()
                    ? SessionContextBuilder.build(memory.generation(), question, workMode,
                        history.memoryQuestions(owner.owner(), session, memory.generation()).stream()
                                .filter(item -> !AssistantMemoryLanguage.privateDeclaration(item.question()))
                                .map(item -> new Source(item.turnId(), item.question())).toList())
                    : Context.empty();
            return new Reservation(owner, session, turn, lease, previous, context, generation(memory), personal, memory == null || memory.enabled());
        }));
    }

    /** 模型前再次确认所有人和当前策略修订，归属已变时释放执行权。 */
    public void verifyOwner(Reservation pending, String token) throws IOException, InterruptedException {
        if (!pending.owner().equals(authority.owner(token))) {
            throw new Rejected(409);
        }
    }

    /** 排队后开始取证前复核执行权和清除世代，保存事务仍对执行中的更新设围栏。 */
    public void verifyExecution(Reservation pending, String token) throws IOException, InterruptedException {
        verifyOwner(pending, token);
        var request = history.request(pending.sessionId(), pending.turnId());
        if (request == null || !request.leaseLive() || !pending.lease().equals(request.leaseToken())) throw new Rejected(409);
        if ((pending.context().used() || !pending.previousQuestions().isEmpty())
                && generation(history.memory(pending.owner().owner(), pending.sessionId())) != pending.memoryGeneration()) {
            throw new Rejected(409);
        }
    }

    /** 显式选择优先。自动匹配仅用于普通持久回合，并且只装配当前所有人的确认文本。 */
    public PreparedContext context(Reservation pending, String question, String workMode, Jwt caller) throws IOException, InterruptedException {
        long captureRevision = pending.automaticEligible() && AssistantPersonalMemory.canRead(caller)
                ? automatic.declarationRevision(pending.owner().owner(), question) : 0;
        if (pending.personal() != null) {
            if (!AssistantPersonalMemory.canRead(caller)) throw new Rejected(403);
            var note = memory.exact(caller.getTokenValue(), List.of(pending.personal()), pending.owner()).getFirst();
            return new PreparedContext(SessionContextBuilder.withSelectedSource(pending.context(), question, workMode, note.text()),
                    pending.personal(), 0, captureRevision);
        }
        if (!pending.automaticEligible()) return new PreparedContext(pending.context(), null, 0, 0);
        if (captureRevision != 0) {
            return new PreparedContext(pending.context().onlyLocal(), null, 0, captureRevision);
        }
        var match = automatic.match(pending.owner(), caller, question);
        if (match == null) return new PreparedContext(pending.context(), null, 0, 0);
        var context = SessionContextBuilder.withSelectedSource(pending.context(), question, workMode, match.entry().text());
        return context == pending.context() ? new PreparedContext(context, null, 0, 0)
                : new PreparedContext(context, match.entry().reference(), match.revision(), 0);
    }

    /** 项目列表使用本人长期记忆开关，最终项目内容仍由 Planning 单独授权。 */
    public long discoverProjectRevision(Reservation pending, Jwt caller) {
        return pending.automaticEligible() && AssistantPersonalMemory.canRead(caller)
                ? automatic.enabledRevision(pending.owner().owner()) : 0;
    }

    /** 归档或过期后，旧执行者无法提交。回合与请求终态同一事务落库。 */
    public Turn complete(Reservation pending, PreparedContext used, long projectPolicy, String question,
                         JsonNode answer, long millis, Jwt caller)
            throws IOException, InterruptedException {
        verifyOwner(pending, caller.getTokenValue());
        if ((used.personal() != null || projectPolicy != 0) && !AssistantPersonalMemory.canRead(caller)) throw new Rejected(409);
        long automaticPolicy = used.automaticRevision() == 0 ? projectPolicy : used.automaticRevision();
        if (projectPolicy != 0 && automaticPolicy != projectPolicy) throw new Rejected(409);
        transaction.executeWithoutResult(status -> {
            var row = history.lockSession(pending.owner().owner(), pending.sessionId());
            if (row == null || row.archived()) throw new Rejected(409);
            var memory = history.memory(pending.owner().owner(), pending.sessionId());
            boolean sameGeneration = generation(memory) == pending.memoryGeneration();
            // 清空与保存共用会话锁：携带旧上下文的回合拒绝提交，无上下文的旧回合可以保存，但不纳入当前记忆。
            if (!sameGeneration && (pending.context().used() || !pending.previousQuestions().isEmpty() || automaticPolicy != 0)) {
                throw new Rejected(409);
            }
            var owner = pending.owner().owner();
            if (automaticPolicy != 0) automatic.requireCurrent(owner, automaticPolicy);
            if (sameGeneration && used.captureRevision() != 0 && AssistantPersonalMemory.canRead(caller)) {
                automatic.capture(owner, pending.sessionId(), pending.turnId(), question, used.captureRevision());
            }
            if (used.personal() != null) this.memory.requireCurrentForSave(owner, used.personal());
            if (history.finish(pending.sessionId(), pending.turnId(), pending.lease(), State.SAVED.code) != 1) {
                throw new Rejected(409);
            }
            Long sourceGeneration = sameGeneration && memory != null && memory.enabled() ? memory.generation() : null;
            history.saveTurn(pending.sessionId(), new TurnRow(pending.turnId(), question,
                    json.writeValueAsString(LocalBusinessAnswer.forHistory(memoryReceipt(answer, pending, used.personal(), automaticPolicy))),
                    "V2", millis), sourceGeneration);
            history.touch(pending.owner().owner(), pending.sessionId());
        });
        return replay(pending, caller);
    }

    private static long generation(MemoryRow memory) {
        return memory == null ? 0 : memory.generation();
    }

    /** 回放围栏只需要世代和用量，持久化回执不保存摘要、历史问题或来源标识。 */
    private static JsonNode memoryReceipt(JsonNode answer, Reservation pending, Reference personal, long automaticPolicy) {
        var context = pending.context();
        if (!context.used() && pending.previousQuestions().isEmpty() && personal == null && automaticPolicy == 0) return answer;
        ObjectNode receipt = (ObjectNode) answer.deepCopy();
        if (personal != null) {
            receipt.putObject(AssistantHistoryReads.PERSONAL_REFERENCE)
                    .put("id", personal.id()).put("revision", personal.revision());
        }
        if (automaticPolicy != 0) receipt.put(AssistantHistoryReads.AUTOMATIC_MEMORY, automaticPolicy);
        if (!context.used() && pending.previousQuestions().isEmpty()) return receipt;
        var usage = receipt.putObject(AssistantHistoryReads.MEMORY_USAGE);
        if (context.used()) {
            usage.put("generation", context.generation())
                    .put("estimatedTokens", context.estimatedTokens()).put("sourceCount", context.sourceCount());
        } else {
            // 未设置时仍允许兼容追问。为新保存的派生内容加世代 0，首次明确设置后同样失效。
            usage.put("generation", 0).put("sourceCount", 1)
                    .put("estimatedTokens", pending.previousQuestions().getLast().getBytes(StandardCharsets.UTF_8).length);
        }
        return receipt;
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
        return requestDigest(sequence, question, followUp, modelSelection, workMode, null, null, null);
    }

    static byte[] requestDigest(long sequence, String question, boolean followUp, String modelSelection,
                                String workMode, Reference personal, String projectReference, String knowledgeReference) {
        String original = sequence + "\n" + followUp + "\n" + question;
        String base = modelSelection.equals("auto") && workMode.equals("question") ? original
                : "model:" + modelSelection + "\nwork:" + workMode + "\n" + original;
        if (personal != null) base = "memory:" + personal.id() + "@" + personal.revision() + "\n" + base;
        if (projectReference != null) base = "project:" + projectReference + "\n" + base;
        if (knowledgeReference != null) base = "knowledge:" + knowledgeReference + "\n" + base;
        return digest(base);
    }

    private static byte[] digest(String input) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException invalidRuntime) {
            throw new IllegalStateException(invalidRuntime);
        }
    }

    /** 租约保留接纳时的私有记忆世代，数据库提交会再次复核。 */
    public record Reservation(OwnerProof owner, String sessionId, String turnId, String lease, List<String> previousQuestions,
                              Context context, long memoryGeneration, Reference personal, boolean automaticEligible) {
        public boolean saved() { return lease == null; }
    }

    /** 本回合实际选用的精确记忆与开关修订，仅在私有回执中保存引用。 */
    public record PreparedContext(Context window, Reference personal, long automaticRevision, long captureRevision) {}

    public record Cancellation(boolean stopped, String lease) {}

    private enum State {
        SAVED("SAVED"), FAILED("FAILED"), CANCELLED("CANCELLED");
        private final String code;
        State(String code) { this.code = code; }
    }
}
