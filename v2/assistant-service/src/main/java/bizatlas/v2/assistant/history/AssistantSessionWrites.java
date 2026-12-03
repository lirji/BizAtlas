package bizatlas.v2.assistant.history;

import bizatlas.contract.error.SystemException;

import bizatlas.v2.assistant.AssistantErrorCode;

import java.io.IOException;
import java.util.Objects;
import java.util.function.Function;

import bizatlas.v2.assistant.history.AssistantHistoryReads.Rejected;
import bizatlas.v2.assistant.history.AssistantHistoryReads.Session;
import bizatlas.v2.assistant.history.AssistantHistorySql.Owner;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 私有会话按原所有人和稳定 UUID 写入，同一事务保存生命周期审计。 */
final class AssistantSessionWrites {
    private final AssistantHistorySql history;
    private final AssistantHistoryReads authority;
    private final TransactionTemplate transaction;

    AssistantSessionWrites(AssistantHistorySql history, AssistantHistoryReads authority, PlatformTransactionManager manager) {
        this.history = history;
        this.authority = authority;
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
