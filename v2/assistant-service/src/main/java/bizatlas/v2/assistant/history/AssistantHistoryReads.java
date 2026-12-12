package bizatlas.v2.assistant.history;

import bizatlas.contract.error.InfrastructureException;

import bizatlas.v2.assistant.AssistantErrorCode;
import bizatlas.v2.assistant.AssistantHttpBody;
import bizatlas.v2.assistant.ConversationGraph;
import bizatlas.v2.assistant.ConversationBusinessTools;
import bizatlas.v2.assistant.LocalBusinessAnswer;
import bizatlas.v2.assistant.ReferenceBusinessAnswer;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import bizatlas.v2.assistant.ReferenceAssistant;
import bizatlas.v2.assistant.history.AssistantHistorySql.MemoryRow;
import bizatlas.v2.assistant.history.AssistantHistorySql.Owner;
import bizatlas.v2.assistant.history.AssistantHistorySql.SessionRow;
import bizatlas.v2.assistant.history.AssistantHistorySql.TurnRow;
import bizatlas.v2.assistant.history.AssistantPersonalMemory.Reference;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 资料仍来自原始历史回执，当前账号、空间和披露证据始终以知识权威为准。 */
public final class AssistantHistoryReads implements AutoCloseable {
    static final String AUTOMATIC_MEMORY = "automaticMemoryRevision";
    public static final String PROJECT_CONTEXT = "projectContext";
    static final String MEMORY_USAGE = "memoryUsage";
    static final String PERSONAL_REFERENCE = "personalMemoryReference";
    private static final int MAX_REFERENCES = 25;
    private static final int MAX_RECEIPT_BYTES = 64 * 1024;
    /** 历史页面全部旧回合和重试共用补查预算，已授权摘录仍沿原流程读取。 */
    private static final long POINT_LOOKUP_NANOS = Duration.ofSeconds(2).toNanos();
    private static final Pattern KNOWLEDGE_ID = Pattern.compile("[a-z][a-z0-9-]*(\\.[a-z][a-z0-9-]*)+");
    private final URI authority = ReferenceAssistant.localOrigin("BIZATLAS_V2_AUTHORITY_ORIGIN", "http://127.0.0.1:18814");
    private final HttpClient http = ReferenceAssistant.transport();
    private final AssistantHistorySql history;
    private final AssistantPersonalMemorySql personal;
    private final AssistantAutomaticMemorySql automatic;
    private final boolean automaticEnabled;
    private final TransactionTemplate snapshot;
    private final ObjectMapper json;

    AssistantHistoryReads(AssistantHistorySql history, AssistantPersonalMemorySql personal, AssistantAutomaticMemorySql automatic,
                          boolean automaticEnabled, PlatformTransactionManager manager, ObjectMapper json) {
        this.history = history;
        this.personal = personal;
        this.automatic = automatic;
        this.automaticEnabled = automaticEnabled;
        this.json = json;
        snapshot = new TransactionTemplate(manager);
        snapshot.setReadOnly(true);
        snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        snapshot.setTimeout(5);
    }

    /** 会话标题也是私有数据，返回前再次确认当前绑定。 */
    List<Session> list(String token) throws IOException, InterruptedException {
        return consistent(token, owner -> history.sessions(owner.owner()).stream().map(Session::from).toList());
    }

    /** 数据库事务只读取本地快照，出事务后向权威检查该页的精确证据。 */
    Result get(String id, Jwt caller) throws IOException, InterruptedException {
        long pointDeadline = System.nanoTime() + POINT_LOOKUP_NANOS;
        return consistent(caller.getTokenValue(), owner -> {
            var stored = snapshot.execute(status -> {
                var session = history.session(owner.owner(), id);
                return session == null ? null : new Stored(session, history.turns(owner.owner(), id), history.memory(owner.owner(), id));
            });
            if (stored == null) {
                throw new Rejected(404);
            }
            var permissions = new HashMap<Evidence, Boolean>();
            var turns = new ArrayList<Turn>();
            for (var row : stored.turns().reversed()) {
                var answer = authorizedAnswer(row, owner.epoch(), caller, permissions, stored.memory(), pointDeadline);
                turns.add(new Turn(row.id(), row.question(), answer, row.elapsedMillis()));
            }
            return new Result(Session.from(stored.session()), List.copyOf(turns));
        }, (response, owner) -> {
            if (response.turns().stream().noneMatch(turn -> dependsOnContext(turn.answer()))) return response;
            var verified = new ArrayList<Turn>();
            for (var turn : response.turns()) {
                verified.add(withAnswer(turn, verifyProjectContext(turn.answer(), turn.question(), caller)));
            }
            var current = history.memory(owner.owner(), id);
            return new Result(response.session(), verified.stream()
                    .map(turn -> inMemoryScope(turn, current, owner.owner(), caller)).toList());
        });
    }

    /** 幂等回放单个回合也重新核对所有人和精确来源。 */
    Turn replay(String id, String turnId, Jwt caller) throws IOException, InterruptedException {
        long pointDeadline = System.nanoTime() + POINT_LOOKUP_NANOS;
        return consistent(caller.getTokenValue(), owner -> {
            var row = history.turn(owner.owner(), id, turnId);
            if (row == null) {
                throw new Rejected(404);
            }
            var answer = authorizedAnswer(row, owner.epoch(), caller, new HashMap<>(), history.memory(owner.owner(), id), pointDeadline);
            return new Turn(row.id(), row.question(), answer, row.elapsedMillis());
        }, (receipt, owner) -> {
            if (!dependsOnContext(receipt.answer())) return receipt;
            var verified = withAnswer(receipt, verifyProjectContext(receipt.answer(), receipt.question(), caller));
            return inMemoryScope(verified, history.memory(owner.owner(), id), owner.owner(), caller);
        });
    }

    /** 只交接原所有人的单个已保存缺口，并保留不会受回放文案改变的原始回执指纹。 */
    ProductionGap productionGap(String session, String turn, int finding, Jwt caller) throws IOException, InterruptedException {
        String token = caller.getTokenValue();
        long pointDeadline = System.nanoTime() + POINT_LOOKUP_NANOS;
        return consistent(token, owner -> {
            var row = history.turn(owner.owner(), session, turn);
            if (row == null) throw new Rejected(404);
            var authorized = authorizedAnswer(row, owner.epoch(), caller, new HashMap<>(), history.memory(owner.owner(), session), pointDeadline);
            if (authorized == null) throw new Rejected(409);
            var selected = AssistantProductionGap.select(row, authorized, finding);
            if (selected == null) throw new Rejected(404);
            if (selected.emptyEvidence()) verifyGapRelease(selected.sequence(), owner.epoch(), token);
            var fingerprint = json.writeValueAsString(List.of(session, turn, row.answerFormat(), row.question(), row.answer(), finding));
            var gap = new ProductionGap(session, turn, finding, row.answerFormat(), selected.kind(), selected.sequence(),
                    receiptDigest(fingerprint), owner.epoch(), selected.text());
            return new GuardedGap(gap, authorized);
        }, (candidate, owner) -> {
            if (dependsOnContext(candidate.answer())) {
                var verified = verifyProjectContext(candidate.answer(), null, caller);
                if (verified == null || !contextAllows(verified, history.memory(owner.owner(), session), owner.owner(), caller)) {
                    throw new Rejected(409);
                }
            }
            return candidate;
        }).gap();
    }

    /** 只返回当前会话的设置回执，并要求前后两次权威主体一致。 */
    MemorySettings memory(String id, String token) throws IOException, InterruptedException {
        return consistent(token, owner -> snapshot.execute(status -> {
            if (history.session(owner.owner(), id) == null) throw new Rejected(404);
            return MemorySettings.from(history.memory(owner.owner(), id));
        }));
    }

    private static boolean mentionsMemory(JsonNode answer) {
        return answer != null && answer.has(MEMORY_USAGE);
    }

    /** 只有当前启用且世代匹配的回执可披露，旧回合的原问题仍能从历史查看。 */
    static boolean memoryAllows(JsonNode answer, MemoryRow current) {
        if (!mentionsMemory(answer)) return true;
        var generation = answer.path(MEMORY_USAGE).path("generation");
        if (!generation.isIntegralNumber() || !generation.canConvertToLong()) return false;
        long claimed = generation.asLong();
        return claimed == 0 ? current == null
                : claimed > 0 && current != null && current.enabled() && claimed == current.generation();
    }

    private static boolean dependsOnContext(JsonNode answer) {
        return mentionsMemory(answer)
                || answer != null && (answer.has(PERSONAL_REFERENCE) || answer.has(AUTOMATIC_MEMORY) || projectContext(answer) || ConversationBusinessTools.hasProjectOptions(answer));
    }

    private boolean contextAllows(JsonNode answer, MemoryRow current, Owner owner, Jwt caller) {
        if (!memoryAllows(answer, current)) return false;
        if (answer == null) return true;
        if (answer.has(AUTOMATIC_MEMORY)
                && (!AssistantPersonalMemory.canRead(caller) || !allowsAutomatic(answer.path(AUTOMATIC_MEMORY), owner))) return false;
        if (!answer.has(PERSONAL_REFERENCE)) return true;
        var node = answer.path(PERSONAL_REFERENCE);
        var revision = node.path("revision");
        String id = node.path("id").asText("");
        return AssistantPersonalMemory.canRead(caller) && id.length() == 36
                && revision.isIntegralNumber() && revision.canConvertToLong() && revision.asLong() > 0
                && personal.countCurrent(owner, List.of(new Reference(id, revision.asLong()))) == 1;
    }

    private boolean allowsAutomatic(JsonNode revision, Owner owner) {
        if (!automaticEnabled || !revision.isIntegralNumber() || !revision.canConvertToLong() || revision.asLong() < 1) return false;
        var settings = automatic.settings(owner);
        return settings != null && settings.enabled() && settings.revision() == revision.asLong();
    }

    private Turn inMemoryScope(Turn receipt, MemoryRow current, Owner owner, Jwt caller) {
        if (contextAllows(receipt.answer(), current, owner, caller)) return receipt;
        return withAnswer(receipt, null);
    }

    private static Turn withAnswer(Turn receipt, JsonNode answer) {
        return answer == receipt.answer() ? receipt : new Turn(receipt.id(), receipt.question(), answer, receipt.elapsedMillis());
    }

    private static boolean projectContext(JsonNode answer) {
        return answer != null && answer.path(PROJECT_CONTEXT).asBoolean(false);
    }

    /** 项目权威在最后一次身份复核之后检查，随后才核查本地世代和个人修订。 */
    private JsonNode verifyProjectContext(JsonNode answer, String question, Jwt caller) throws InterruptedException {
        if (!projectContext(answer) && !ConversationBusinessTools.hasProjectOptions(answer)) return answer;
        var visible = ConversationBusinessTools.replay(answer, caller, http, question);
        if (projectContext(answer) && !ConversationBusinessTools.hasVerifiedProject(visible)) return null;
        return question == null ? visible : LocalBusinessAnswer.replay(visible, question);
    }

    private void verifyGapRelease(long sequence, long epoch, String token) throws IOException, InterruptedException {
        // 空证据仍须核对原始探索发行，避免仅凭旧的正整数标识建立任务。
        var request = request("/api/v2/knowledge/reference/releases/" + sequence + "/memberships/verify", token)
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString("{\"references\":[]}")).build();
        var proof = read(request);
        if (proof.path("policyEpoch").asLong() != epoch) throw new Changed();
        if (proof.path("sequence").asLong() != sequence || !proof.path("members").isArray() || !proof.path("members").isEmpty()) {
            throw new Rejected(503);
        }
    }

    private static String receiptDigest(String original) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(original.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private <T> T consistent(String token, AuthorizedRead<T> action) throws IOException, InterruptedException {
        return consistent(token, action, (data, owner) -> data);
    }

    @FunctionalInterface
    private interface FinalFence<T> {
        T apply(T value, OwnerProof owner) throws IOException, InterruptedException;
    }

    private <T> T consistent(String token, AuthorizedRead<T> action, FinalFence<T> finalFence)
            throws IOException, InterruptedException {
        for (int attempt = 0; attempt < 2; attempt++) {
            var owner = owner(token);
            T data;
            try {
                data = action.apply(owner);
            } catch (Changed stale) {
                continue;
            }
            if (owner.equals(owner(token))) {
                // 在最后一次权威身份请求之后复核本地记忆，避免其等待期间的清空被旧快照遮蔽。
                return finalFence.apply(data, owner);
            }
        }
        throw new Rejected(503);
    }

    private JsonNode authorizedAnswer(TurnRow row, long epoch, Jwt caller, Map<Evidence, Boolean> permissions, MemoryRow memory,
                                      long pointDeadline)
            throws IOException, InterruptedException {
        String token = caller.getTokenValue();
        boolean legacy = "V1".equals(row.answerFormat());
        if (!legacy && !"V2".equals(row.answerFormat())) {
            return null;
        }
        var answer = json.readTree(row.answer());
        if (!legacy && !memoryAllows(answer, memory)) return null;
        var knowledge = answer.path(legacy ? "knowledge" : "evidence");
        var context = legacy ? answer.path("release") : answer;
        String release = context.path("sequence").asText("");
        if (!knowledge.isArray() || knowledge.size() > MAX_REFERENCES || !ReferenceAssistant.validExactNumber(release)
                || legacy && !"reference".equals(context.path("workspace").asText(""))) {
            return null;
        }
        if (knowledge.isEmpty()) {
            boolean mayRead = legacy ? answer.path("snapshot").asLong() == epoch
                    : "INSUFFICIENT_EVIDENCE".equals(answer.path("status").asText(""));
            // 无知识引用的回合仍可能有单独的图谱结果。图谱路径的授权不能由缺证状态替代。
            return mayRead ? disclose(answer, row.question(), legacy, caller, pointDeadline) : null;
        }
        var references = new ArrayList<String>();
        for (var item : knowledge) {
            var ref = item.path(legacy ? "ref" : "reference");
            String id = ref.path(legacy ? "id" : "knowledgeId").asText("");
            String version = ref.path("version").asText("");
            boolean exactContext = legacy ? "reference".equals(ref.path("workspace").asText("")) : release.equals(ref.path("sequence").asText(""));
            if (!exactContext || id.length() > 191
                    || !KNOWLEDGE_ID.matcher(id).matches() || !ReferenceAssistant.validExactNumber(version)) {
                return null;
            }
            references.add(id + "@" + version);
        }
        var evidence = new Evidence(release, references.stream().distinct().sorted().toList());
        if (!permissions.containsKey(evidence)) {
            permissions.put(evidence, verifies(evidence, epoch, token));
        }
        return permissions.get(evidence) ? disclose(answer, row.question(), legacy, caller, pointDeadline) : null;
    }

    private JsonNode disclose(JsonNode answer, String question, boolean legacy, Jwt caller, long pointDeadline) throws InterruptedException {
        var budget = Duration.ofNanos(Math.max(0, pointDeadline - System.nanoTime()));
        var reviewed = legacy ? answer : ReferenceBusinessAnswer.replay(answer, question, caller.getTokenValue(), http, authority, budget);
        var graph = ConversationGraph.replay(reviewed, caller.getTokenValue(), http);
        // 项目工具仍待出事务后的最终复核，此时只保留内部组装版本。
        if (projectContext(graph) || ConversationBusinessTools.hasProjectOptions(graph)) return graph;
        var authorized = ConversationBusinessTools.replay(graph, caller, http, question);
        return legacy ? authorized : LocalBusinessAnswer.replay(authorized, question);
    }

    /** 写入前也从权威确认当前所有人，应用从不接受客户端的所有人参数。 */
    OwnerProof owner(String token) throws IOException, InterruptedException {
        var detail = read(request("/api/v2/knowledge/reference/assistant-owner", token).GET().build());
        var owner = detail.path("owner");
        var result = new OwnerProof(new Owner(owner.path("spaceId").asLong(), owner.path("accountId").asLong()),
                detail.path("policyEpoch").asLong());
        if (result.owner().spaceId() < 1 || result.owner().accountId() < 1 || result.epoch() < 1) {
            throw new InfrastructureException(AssistantErrorCode.HISTORY_IDENTITY_UNCONFIRMED);
        }
        return result;
    }

    /** 取得独立任务的当前本人范围。数据库所有承办记录都按此范围读取与修改。 */
    public TaskOwner taskOwner(String token) throws IOException, InterruptedException {
        var current = owner(token);
        return new TaskOwner(current.owner().spaceId(), current.owner().accountId(), current.epoch());
    }

    /** 在任务工具执行前及披露回执前核对创建时的权威策略和完整精确资料范围。 */
    public void verifyTaskSources(TaskOwner scope, long sequence, List<String> references, String token)
            throws IOException, InterruptedException {
        try {
            if (!verifies(new Evidence(Long.toString(sequence), references), scope.policyEpoch(), token)) {
                throw new Rejected(403);
            }
        } catch (Changed stale) {
            throw new Rejected(409);
        }
        if (!scope.equals(taskOwner(token))) throw new Rejected(409);
    }

    /** 参考任务数据库使用的个人范围和当前策略版本，禁止从请求体构建。 */
    public record TaskOwner(long spaceId, long accountId, long policyEpoch) {}

    private boolean verifies(Evidence evidence, long epoch, String token) throws IOException, InterruptedException {
        var request = request("/api/v2/knowledge/reference/releases/" + evidence.release() + "/assistant-history/verify", token)
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofByteArray(
                        json.writeValueAsBytes(Map.of("references", evidence.refs())))).build();
        var reply = read(request);
        if (reply.path("policyEpoch").asLong() != epoch) {
            throw new Changed();
        }
        if (reply.path("sequence").asLong() != Long.parseLong(evidence.release()) || !reply.path("allowed").isBoolean()) {
            throw new InfrastructureException(AssistantErrorCode.HISTORY_REFERENCE_MISMATCH);
        }
        return reply.path("allowed").asBoolean();
    }

    /** 按当前令牌回读团队身份，回执必须与请求的团队标识相符。 */
    TeamProof team(String token, String workspace) throws IOException, InterruptedException {
        var detail = read(request("/internal/v2/identity/teams/" + workspace + "/assistant-memory", token).GET().build());
        var proof = new TeamProof(detail.path("workspaceId").asLong(), detail.path("accountId").asLong(),
                detail.path("policyEpoch").asLong(), detail.path("mayShare").asBoolean());
        if (!workspace.equals(detail.path("workspace").asText()) || proof.workspaceId() < 1
                || proof.accountId() < 1 || proof.epoch() < 1 || !detail.path("mayShare").isBoolean()) {
            throw new Rejected(503);
        }
        return proof;
    }

    private HttpRequest.Builder request(String path, String token) {
        return HttpRequest.newBuilder(authority.resolve(path)).timeout(Duration.ofSeconds(4)).header("Authorization", "Bearer " + token);
    }

    private JsonNode read(HttpRequest request) throws IOException, InterruptedException {
        var response = AssistantHttpBody.read(http, request, MAX_RECEIPT_BYTES);
        if (response.statusCode() != 200) {
            throw new Rejected(response.statusCode() == 401 || response.statusCode() == 403 || response.statusCode() == 404 ? 403 : 503);
        }
        var result = json.readTree(new String(response.body(), StandardCharsets.UTF_8));
        if (result == null || !result.isObject()) {
            throw new InfrastructureException(AssistantErrorCode.HISTORY_RECEIPT_INCOMPLETE);
        }
        return result;
    }

    @Override
    public void close() {
        http.close();
    }

    private interface AuthorizedRead<T> {
        T apply(OwnerProof owner) throws IOException, InterruptedException;
    }

    record OwnerProof(Owner owner, long epoch) {}
    record TeamProof(long workspaceId, long accountId, long epoch, boolean mayShare) {}
    private record Evidence(String release, List<String> refs) {}
    private record Stored(SessionRow session, List<TurnRow> turns, MemoryRow memory) {}
    private record GuardedGap(ProductionGap gap, JsonNode answer) {}
    record MemorySettings(boolean enabled, boolean configured, long generation) {
        static MemorySettings from(MemoryRow row) {
            return row == null ? new MemorySettings(false, false, 0) : new MemorySettings(row.enabled(), true, row.generation());
        }
    }
    record Result(Session session, List<Turn> turns) {}
    record Session(String id, String label, boolean archived) {
        static Session from(SessionRow row) { return new Session(row.id(), row.label(), row.archived()); }
    }
    public record Turn(String id, String question, JsonNode answer, long elapsedMillis) {}
    record ProductionGap(String session, String turn, int finding, String format, String kind, long sequence,
                         String receiptDigest, long policyEpoch, String text) {}

    public static final class Rejected extends RuntimeException {
        final int status;
        Rejected(int status) { this.status = status; }
        public int statusCode() { return status; }
    }
    private static final class Changed extends RuntimeException {}
}
