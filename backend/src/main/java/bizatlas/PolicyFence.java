package bizatlas;

import java.util.*;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** 授权、知识和结果披露共用一次读取栅栏。 */
@Service
class PolicyFence {
    private final AtlasMapper mapper;
    private final TransactionTemplate snapshot;
    private final TransactionTemplate writer;
    private final TransactionTemplate seedWriter;

    record Access(long id, String key, String label, boolean admin) {}
    private record Checked<T>(boolean changed, T value) {}

    PolicyFence(AtlasMapper mapper, PlatformTransactionManager transactionManager,
                @Value("${bizatlas.seed.install-timeout-seconds}") int seedInstallTimeoutSeconds) {
        this.mapper = mapper;
        snapshot = new TransactionTemplate(transactionManager);
        snapshot.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        snapshot.setTimeout(8);
        writer = new TransactionTemplate(transactionManager);
        writer.setTimeout(10);
        seedWriter = new TransactionTemplate(transactionManager);
        // 累计清单需要逐一确认旧版本引用，发行事务使用独立且仍有上限的预算。
        seedWriter.setTimeout(seedInstallTimeoutSeconds);
    }

    /** 最终在主库事务内显式加共享锁做当前读，锁持有至事务结束。 */
    <T> T protect(Function<Long, T> load) {
        for (int attempt = 0; attempt < 2; ++attempt) {
            Checked<T> result = snapshot.execute(status -> {
                long before = mapper.epoch();
                T value = load.apply(before);
                long after = mapper.currentEpoch();
                return new Checked<>(before != after, value);
            });
            if (!result.changed()) return result.value();
        }
        throw ApiError.unavailable();
    }

    /** 所有会改变披露范围的命令先取同一把锁，并在事务提交前更新 epoch。 */
    <T> T change(Supplier<T> command) {
        return change(command, value -> true);
    }

    <T> T change(Supplier<T> command, Predicate<T> changed) {
        return write(writer, command, changed);
    }

    /** 启动导入逐份校验累计清单，单份发行原子入库的时限独立于在线权限写入。 */
    boolean installSeed(Supplier<Boolean> command) {
        return Boolean.TRUE.equals(write(seedWriter, command, Boolean.TRUE::equals));
    }

    private <T> T write(TransactionTemplate transaction, Supplier<T> command, Predicate<T> changed) {
        return transaction.execute(status -> {
            mapper.lockEpoch();
            T result = command.get();
            if (changed.test(result)) mapper.advanceEpoch();
            return result;
        });
    }

    /** 用执行者实时授权处理成员撤回。首期保留在内部维护边界。 */
    void revokeReader(String actor, String workspace, String reader) {
        change(() -> {
            if (!mapper.isAdministrator(workspace, actor)) throw ApiError.forbidden();
            int modified = mapper.revokeReader(workspace, reader);
            if (modified > 0) mapper.auditRevocation(workspace, actor, reader);
            return modified;
        }, modified -> modified > 0);
    }

    Access require(String login, String key) {
        var spaces = workspaces(login);
        return spaces.stream().filter(s -> key == null || s.key().equals(key)).findFirst().orElseThrow(ApiError::forbidden);
    }

    Map<String, Object> session(String login) {
        return protect(epoch -> {
            var spaces = workspaces(login);
            var active = spaces.stream().findFirst().orElseThrow(ApiError::forbidden);
            return Map.of("activeWorkspace", active.key(), "username", login,
                    "workspaces", spaces.stream().map(s -> Map.of("key", s.key(), "label", s.label())).toList(),
                    "permissions", active.admin() ? List.of("KNOWLEDGE_READ", "WORKSPACE_ADMIN") : List.of("KNOWLEDGE_READ"));
        });
    }

    private List<Access> workspaces(String login) {
        return mapper.workspaces(login).stream().map(s -> new Access(((Number) s.get("id")).longValue(),
                (String) s.get("key"), (String) s.get("label"), Boolean.TRUE.equals(s.get("admin"))
                || s.get("admin") instanceof Number number && number.intValue() == 1)).toList();
    }
}
