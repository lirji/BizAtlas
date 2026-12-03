package bizatlas.identity;

import java.util.*;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import bizatlas.common.ApiError;
import bizatlas.configuration.SeedProperties;

/**
 * 为 V1 权威读取和改变披露范围的写操作协调同一策略修订。
 *
 * <p>读取先在独立的重复读事务中装配结果，提交前用共享锁读取最新修订。发布、撤回和授予变更
 * 持排他锁完成业务更新和修订推进。这样可以发现查询装配期间提交的披露变更。
 */
@Service
public class PolicyFence {
    public static final String REFERENCE_WORKSPACE = "reference";
    private final IdentityMapper mapper;
    private final TransactionTemplate snapshot;
    private final TransactionTemplate writer;
    private final TransactionTemplate seedWriter;

    /** 工作区角色的持久化键与 MySQL 授权查询一致。 */
    public enum WorkspaceRole {
        ADMIN("ADMIN"), READER("READER");
        private final String code;
        WorkspaceRole(String code) { this.code = code; }
        public String code() { return code; }
    }

    public record Access(long id, String key, String label, boolean admin) {}
    public record Actor(long id, String personKey) {}
    private record Checked<T>(boolean changed, T value) {}

    PolicyFence(IdentityMapper mapper, PlatformTransactionManager transactionManager,
                SeedProperties seed) {
        this.mapper = mapper;
        snapshot = new TransactionTemplate(transactionManager);
        snapshot.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        snapshot.setTimeout(8);
        writer = new TransactionTemplate(transactionManager);
        writer.setTimeout(10);
        seedWriter = new TransactionTemplate(transactionManager);
        // 累计清单需要逐一确认旧版本引用，发行事务使用独立且仍有上限的预算。
        seedWriter.setTimeout(seed.installTimeoutSeconds());
    }

    /**
     * 在同一读快照装配结果，随后以加共享锁的当前读确认披露修订。
     *
     * @param load 接收本次快照修订的本地读取逻辑，可能因并发变更执行两次
     * @return 经确认的结果
     * @throws bizatlas.common.ApiError.Problem 两次读取均遇到并发策略变化时抛出不可用错误
     */
    public <T> T protect(Function<Long, T> load) {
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
    public <T> T change(Supplier<T> command) {
        return change(command, value -> true);
    }

    /** 只有命令实际改变披露范围时才推进修订，幂等重放或作者私有操作可保持原值。 */
    public <T> T change(Supplier<T> command, Predicate<T> changed) {
        return write(writer, command, changed);
    }

    /** 启动导入逐份校验累计清单，单份发行原子入库的时限独立于在线权限写入。 */
    public boolean installSeed(Supplier<Boolean> command) {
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
    public void revokeReader(String actor, String workspace, String reader) {
        change(() -> {
            if (!mapper.isAdministrator(workspace, actor)) throw ApiError.forbidden();
            int modified = mapper.revokeReader(workspace, reader);
            if (modified > 0) mapper.auditRevocation(workspace, actor, reader);
            return modified;
        }, modified -> modified > 0);
    }

    /** 业务用例仅需账号主键和自然人键，凭据只交给鉴权配置。 */
    public Actor actor(String login) {
        var account = mapper.account(login);
        if (account == null) throw ApiError.forbidden();
        return new Actor(((Number) account.get("id")).longValue(), (String) account.get("personKey"));
    }

    /** 仅在调用方已持有的权限事务中取快照标记。 */
    public long epoch() {
        return mapper.epoch();
    }

    /** 用实时空间权限解析调用方请求的工作区。 */
    public Access require(String login, String key) {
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
