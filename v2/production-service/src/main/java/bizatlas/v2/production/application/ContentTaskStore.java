package bizatlas.v2.production.application;

import java.util.List;

/** 任务和审计均归 Production，读写始终在当前空间及责任人的作用域中执行。 */
public interface ContentTaskStore {
    List<Row> latest(DraftReadStore.Scope scope);
    Row task(DraftReadStore.Scope scope, long id);
    List<Row> batch(DraftReadStore.Scope scope, String batch);
    int create(NewTask task);
    int change(DraftReadStore.Scope scope, Row next, long expected);
    CommandReceipt command(DraftReadStore.Scope scope, String action, String command);
    int audit(DraftReadStore.Scope scope, String action, String command, byte[] digest, String target, String result, String details);
    List<History> history(DraftReadStore.Scope scope, String target);

    record Row(long id, String kind, String title, String status, String input, String result, long revision) {}
    record CommandReceipt(String digest, String result) {}
    record History(long id, String action, String details, String occurredAt) {}

    /** JDBC 回填主键，其余字段在创建时冻结。 */
    final class NewTask {
        private final DraftReadStore.Scope scope;
        private final String kind;
        private final String title;
        private final String input;
        private long id;

        NewTask(DraftReadStore.Scope scope, String kind, String title, String input) {
            this.scope = scope;
            this.kind = kind;
            this.title = title;
            this.input = input;
        }

        long id() { return id; }
    }
}
