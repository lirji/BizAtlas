package bizatlas.v2.assistant.history;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;

import bizatlas.contract.error.SystemException;
import bizatlas.v2.assistant.AssistantErrorCode;
import bizatlas.v2.assistant.history.AssistantHistoryReads.Rejected;
import bizatlas.v2.assistant.history.AssistantHistorySql.Owner;
import bizatlas.v2.assistant.history.AssistantPersonalMemorySql.Row;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 本地权威个人记忆。内容只来自所有人明确保存的正文，属于当前账号和空间。 */
public final class AssistantPersonalMemory {
    static final int MAX_TEXT_POINTS = 1000;
    static final int MAX_QUERY_POINTS = 128;
    private static final int MAX_RESULTS = 50;
    private static final int MAX_EXACT_REFERENCES = 16;

    private final AssistantPersonalMemorySql memory;
    private final AssistantHistoryReads authority;
    private final TransactionTemplate transaction;

    AssistantPersonalMemory(AssistantPersonalMemorySql memory, AssistantHistoryReads authority,
                            PlatformTransactionManager manager) {
        this.memory = memory;
        this.authority = authority;
        this.transaction = new TransactionTemplate(manager);
        transaction.setTimeout(5);
    }

    /** 回合端点的写入权不能代替私人记忆读取权。 */
    static boolean canRead(Jwt caller) {
        return new JwtGrantedAuthoritiesConverter().convert(caller).stream()
                .anyMatch(authority -> authority.getAuthority().equals("SCOPE_assistant.history.read"));
    }

    /** 按本人记忆原文检索，权威绑定之后再次确认返回的内容仍是当前修订。 */
    public List<Entry> find(String token, String query) throws IOException, InterruptedException {
        if (query == null || query.codePointCount(0, query.length()) > MAX_QUERY_POINTS) throw new Rejected(400);
        var owner = authority.owner(token);
        var result = memory.find(owner.owner(), query.strip(), MAX_RESULTS).stream().map(Entry::from).toList();
        confirmOwner(token, owner);
        if (!allCurrent(owner.owner(), result.stream().map(Entry::reference).toList())) throw new Rejected(409);
        return result;
    }

    /** 由调用者显式选择的精确修订全部可见时，按选择顺序返回本地正文。 */
    List<Entry> exact(String token, List<Reference> references, AssistantHistoryReads.OwnerProof expectedOwner) throws IOException, InterruptedException {
        if (references.isEmpty()) return List.of();
        if (references.size() > MAX_EXACT_REFERENCES || references.stream().distinct().count() != references.size()) {
            throw new Rejected(400);
        }
        var owner = authority.owner(token);
        if (!expectedOwner.equals(owner)) throw new Rejected(409);
        var entries = memory.exact(owner.owner(), references).stream().map(Entry::from)
                .collect(Collectors.toUnmodifiableMap(Entry::reference, Function.identity()));
        confirmOwner(token, owner);
        if (entries.size() != references.size() || !allCurrent(owner.owner(), references)) throw new Rejected(409);
        return references.stream().map(entries::get).toList();
    }

    /** 保存回合事务锁住仍存在的精确记忆修订，避免删除与提交先后次序由旧快照判断。 */
    void requireCurrentForSave(Owner owner, Reference reference) {
        if (memory.lockCurrent(owner, reference) == null) throw new Rejected(409);
    }

    /** 同资源重试当前确认文本时返回同一修订，旧修订或墓碑阻止覆盖。 */
    Entry save(String token, String id, Change change) throws IOException, InterruptedException {
        var owner = authority.owner(token);
        var saved = transaction.execute(status -> change.expectedRevision() == 0
                ? create(owner.owner(), id, change) : revise(owner.owner(), id, change));
        confirmOwner(token, owner);
        if (saved == null) throw writeFailed();
        if (!allCurrent(owner.owner(), List.of(saved.reference()))) throw new Rejected(409);
        return saved;
    }

    /** 删除抹除正文与分类，保留同一资源的终态修订，使客户端安全确认已有删除。 */
    void forget(String token, String id, long expected) throws IOException, InterruptedException {
        var owner = authority.owner(token);
        transaction.executeWithoutResult(status -> {
            var current = requireRow(owner.owner(), id);
            if (current.deleted()) {
                if (current.revision() == expected + 1) return;
                throw new Rejected(409);
            }
            if (current.revision() != expected) throw new Rejected(409);
            checkWrite(memory.forget(owner.owner(), id, expected));
        });
        confirmOwner(token, owner);
    }

    private Entry create(Owner owner, String id, Change change) {
        memory.create(owner, id, change.category().code(), change.text());
        var current = requireRow(owner, id);
        if (current.deleted() || current.revision() != 1 || !matches(current, change)) throw new Rejected(409);
        return Entry.from(current);
    }

    private Entry revise(Owner owner, String id, Change change) {
        var current = requireRow(owner, id);
        if (current.deleted()) throw new Rejected(409);
        boolean unchanged = matches(current, change);
        if (unchanged && current.revision() == change.expectedRevision() + 1) return Entry.from(current);
        if (current.revision() != change.expectedRevision()) throw new Rejected(409);
        if (unchanged) return Entry.from(current);
        checkWrite(memory.revise(owner, id, change.expectedRevision(), change.category().code(), change.text()));
        return Entry.from(requireRow(owner, id));
    }

    private static boolean matches(Row current, Change change) {
        return change.category().code().equals(current.category()) && change.text().equals(current.text());
    }

    private Row requireRow(Owner owner, String id) {
        var row = memory.lock(owner, id);
        if (row == null) throw new Rejected(404);
        return row;
    }

    private void confirmOwner(String token, AssistantHistoryReads.OwnerProof proof) throws IOException, InterruptedException {
        if (!proof.equals(authority.owner(token))) throw new Rejected(409);
    }

    private boolean allCurrent(Owner owner, List<Reference> references) {
        if (references.isEmpty()) return true;
        var unique = references.stream().distinct().toList();
        return memory.countCurrent(owner, unique) == unique.size();
    }

    private static void checkWrite(int rows) {
        if (rows != 1) throw writeFailed();
    }

    private static SystemException writeFailed() {
        return new SystemException(AssistantErrorCode.PERSONAL_MEMORY_WRITE_RECEIPT_INVALID);
    }

    /** 分类使用稳定编码，业务事实及决策来自当前所有人明确确认。 */
    public enum MemoryCategory {
        BUSINESS("BUSINESS"), PREFERENCE("PREFERENCE"), FACT("FACT"), DECISION("DECISION"), TASK("TASK");

        private final String code;

        MemoryCategory(String code) { this.code = code; }

        /** 显式编码同时用于 HTTP 与持久化，前端展示可独立翻译。 */
        @com.fasterxml.jackson.annotation.JsonValue
        public String code() { return code; }

        static MemoryCategory read(String code) {
            return Arrays.stream(values()).filter(candidate -> candidate.code.equals(code)).findFirst()
                    .orElseThrow(() -> new Rejected(400));
        }
    }

    /** 返回时只交付当前所有人的可见文本与修订。 */
    public record Entry(String id, MemoryCategory category, String text, long revision) {
        private static Entry from(Row row) {
            return new Entry(row.id(), MemoryCategory.read(row.category()), row.text(), row.revision());
        }

        /** 精确引用用于本地上下文撤权和回放复核，不包含正文。 */
        public Reference reference() { return new Reference(id, revision); }
    }

    public record Reference(String id, long revision) {}

    @Schema(requiredProperties = {"category", "text", "expectedRevision"})
    record Change(MemoryCategory category, @Schema(minLength = 1, maxLength = MAX_TEXT_POINTS) String text,
                  @Schema(minimum = "0") long expectedRevision) {}
}
