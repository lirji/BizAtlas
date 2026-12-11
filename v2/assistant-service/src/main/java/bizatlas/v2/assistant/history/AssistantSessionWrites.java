package bizatlas.v2.assistant.history;

import bizatlas.contract.error.SystemException;

import bizatlas.v2.assistant.AssistantErrorCode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Objects;
import java.util.function.Function;

import bizatlas.v2.assistant.history.AssistantHistoryReads.MemorySettings;
import bizatlas.v2.assistant.history.AssistantHistoryReads.Rejected;
import bizatlas.v2.assistant.history.AssistantHistoryReads.Session;
import bizatlas.v2.assistant.history.AssistantHistorySql.Owner;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 私有会话按原所有人和稳定 UUID 写入，同一事务保存生命周期审计。 */
final class AssistantSessionWrites {
    private final AssistantHistorySql history;
    private final AssistantHistoryReads authority;
    private final AssistantAutomaticMemory automatic;
    private final TransactionTemplate transaction;

    AssistantSessionWrites(AssistantHistorySql history, AssistantHistoryReads authority, AssistantAutomaticMemory automatic,
                           PlatformTransactionManager manager) {
        this.history = history;
        this.authority = authority;
        this.automatic = automatic;
        transaction = new TransactionTemplate(manager);
        transaction.setTimeout(5);
    }

    /** 同一账号与会话标识重放同一标题时复用已有会话。 */
    Created create(String id, String label, String token) throws IOException, InterruptedException {
        return commit(token, owner -> {
            int affected = history.create(owner, id, label);
            var session = require(owner, id);
            if (!label.equals(session.label())) {
                throw new Rejected(409);
            }
            if (affected == 1) {
                history.audit(owner, id, Action.CREATED.code);
            } else if (affected != 0) {
                throw new SystemException(AssistantErrorCode.SESSION_WRITE_RECEIPT_INVALID);
            }
            return new Created(session.id(), session.label());
        });
    }

    /** 归档保留历史正文，条件更新和审计同时提交。 */
    Session archive(String id, String token) throws IOException, InterruptedException {
        return commit(token, owner -> {
            if (history.archive(owner, id) == 1) {
                history.audit(owner, id, Action.ARCHIVED.code);
            }
            return require(owner, id);
        });
    }

    /** 同键重放复用当前会话。异参、旧标题和归档状态均拒绝写入，避免覆盖另一处改名。 */
    Session rename(String id, String command, String expected, String label, String token) throws IOException, InterruptedException {
        byte[] digest = renameDigest(expected, label);
        return commit(token, owner -> {
            var current = history.lockSession(owner, id);
            if (current == null) throw new Rejected(404);
            var prior = history.priorRename(owner, id, command);
            if (prior != null) {
                if (!MessageDigest.isEqual(prior.requestSha(), digest)) throw new Rejected(409);
                return Session.from(current);
            }
            if (current.archived() || !current.label().equals(expected)) throw new Rejected(409);
            if (history.rename(owner, id, label) != 1 || history.auditRename(owner, id, command, digest) != 1) {
                throw new SystemException(AssistantErrorCode.SESSION_WRITE_RECEIPT_INVALID);
            }
            return new Session(id, label, false);
        });
    }

    /** 采用同一会话锁串行化启停、清空与回合提交。显式停用也记录世代，避免重新走旧追问。 */
    MemorySettings memory(String id, boolean enabled, boolean clear, Long expectedGeneration, String token)
            throws IOException, InterruptedException {
        return commit(token, owner -> {
            var session = history.lockSession(owner, id);
            if (session == null) throw new Rejected(404);
            if (session.archived()) throw new Rejected(409);

            var current = MemorySettings.from(history.memory(owner, id));
            if (expectedGeneration != null && expectedGeneration != current.generation()) throw new Rejected(409);
            if (current.configured() && current.enabled() == enabled && !clear) return current;

            int affected = current.configured() ? history.changeMemory(owner, id, current.generation(), enabled)
                    : history.startMemory(owner, id, enabled);
            if (affected != 1) throw new SystemException(AssistantErrorCode.SESSION_WRITE_RECEIPT_INVALID);
            if (clear || !enabled) automatic.clearSession(owner, id);
            return new MemorySettings(enabled, true, current.generation() + 1);
        });
    }

    private static byte[] renameDigest(String expected, String label) {
        try {
            // 旧标题长度区分两个可能含换行或分隔符的原始字符串。
            return MessageDigest.getInstance("SHA-256")
                    .digest((expected.length() + ":" + expected + label).getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException unavailable) {
            var error = AssistantErrorCode.SESSION_WRITE_RECEIPT_INVALID;
            throw new SystemException(error, error.message(), unavailable);
        }
    }

    private <T> T commit(String token, Function<Owner, T> work) throws IOException, InterruptedException {
        var owner = authority.owner(token);
        T result = Objects.requireNonNull(transaction.execute(status -> work.apply(owner.owner())));
        // 本地提交后仍不能向失权主体交付回执。命令可按同一会话标识查明结果。
        if (!owner.equals(authority.owner(token))) {
            throw new Rejected(409);
        }
        return result;
    }

    private Session require(Owner owner, String id) {
        var session = history.session(owner, id);
        if (session == null) {
            throw new Rejected(404);
        }
        return Session.from(session);
    }

    record Created(String id, String label) {}

    private enum Action {
        CREATED("CREATED"), ARCHIVED("ARCHIVED");
        private final String code;
        Action(String code) { this.code = code; }
    }
}
