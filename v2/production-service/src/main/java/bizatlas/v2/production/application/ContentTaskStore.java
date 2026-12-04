package bizatlas.v2.production.application;

import java.util.List;
import java.util.Set;

/** 任务和审计均归 Production，读写始终在当前空间及责任人的作用域中执行。 */
public interface ContentTaskStore {
    List<Row> latest(TaskScope scope);
    Row task(TaskScope scope, long id);
    List<Row> batch(TaskScope scope, String batch);
    int create(NewTask task);
    int change(TaskScope scope, Row next, long expected);
    CommandReceipt command(TaskScope scope, String action, String command);
    int audit(TaskScope scope, String action, String command, byte[] digest, String target, String result, String details);
    List<History> history(TaskScope scope, String target);

    /** 领域是 Authority 本次可授予的范围，任务仍只能由所属空间的当前责任人操作。 */
    record TaskScope(DraftReadStore.Scope identity, Set<String> domains) {
        static TaskScope full(DraftReadStore.Scope identity) {
            return new TaskScope(identity, Set.of(DraftAccess.ALL_DOMAINS));
        }

        public long workspaceId() { return identity.workspaceId(); }
        public long authorId() { return identity.authorId(); }
        public String workspaceKey() { return identity.workspaceKey(); }
        public boolean allDomains() { return domains.contains(DraftAccess.ALL_DOMAINS); }
        public boolean allows(String domain) { return allDomains() || domain != null && domains.contains(domain); }
    }

    record Row(long id, String kind, String title, String status, String input, String result, long revision) {}
    record CommandReceipt(String digest, String result) {}
    record History(long id, String action, String details, String occurredAt) {}

    /** JDBC 回填主键，其余字段在创建时冻结。 */
    final class NewTask {
        private final TaskScope scope;
        private final String kind;
        private final String title;
        private final String input;
        private long id;

        NewTask(TaskScope scope, String kind, String title, String input) {
            this.scope = scope;
            this.kind = kind;
            this.title = title;
            this.input = input;
        }

        long id() { return id; }
    }
}
