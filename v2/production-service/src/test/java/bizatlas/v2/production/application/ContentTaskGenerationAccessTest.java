package bizatlas.v2.production.application;

import java.util.List;
import java.util.Map;
import java.util.Set;

import bizatlas.contract.error.BusinessException;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 用实际任务用例和事务围栏演练 Authority 授权变化，模型与存储端口只接收构拟数据。 */
class ContentTaskGenerationAccessTest {
    private static final String WORKSPACE = "team-pilot";
    private static final String TARGET_DOMAIN = "domain.payment";
    private static final String OTHER_DOMAIN = "domain.coupon";
    private static final String COMMAND = "73c513c9-2e60-46ee-9091-44e60c9c8810";
    private static final DraftCaller CALLER = new DraftCaller("https://identity.test", "editor", "fixture", true);
    private static final ContentTasks.Generate REQUEST = new ContentTasks.Generate(
            1, "RULE", "commerce", TARGET_DOMAIN, "构拟部分退款说明", true, true);

    @Test
    void editorOutsideTaskDomainCannotUseTheGenerator() {
        var app = new Fixture();
        app.taskDomains = Set.of(OTHER_DOMAIN);

        assertSame(ContentTaskErrorCode.MISSING, assertThrows(BusinessException.class, app::generate).error());
        assertEquals(0, app.calls);
        assertEquals(0, app.creates);
    }

    @Test
    void taskOwnerWithoutDraftEditPermissionCannotUseTheGenerator() {
        var app = new Fixture();
        app.editor = false;

        assertSame(DraftSaves.Reason.FORBIDDEN, assertThrows(BusinessException.class, app::generate).error());
        assertEquals(0, app.calls);
        assertEquals(0, app.creates);
    }

    @Test
    void taskDomainRevokedWhileModelRunsLeavesDraftAndTaskUntouched() {
        var app = new Fixture();
        app.duringGeneration = () -> app.taskDomains = Set.of(OTHER_DOMAIN);

        assertSame(ContentTaskErrorCode.MISSING, assertThrows(BusinessException.class, app::generate).error());
        assertEquals(1, app.calls);
        assertEquals(0, app.creates);
        assertEquals(1, app.task.revision());
    }

    @Test
    void persistsUnderBothPermissionsAndReplaysWithoutAnotherExternalCall() {
        var app = new Fixture();

        var created = app.generate();
        assertNotNull(created.generation());
        assertEquals(2, created.task().revision());
        assertEquals(created, app.generate());
        assertEquals(1, app.calls);
        assertEquals(1, app.creates);
    }

    private static final class Fixture implements DraftReadStore, DraftSaveStore, ContentTaskStore, DraftAccess,
            DraftCandidateGenerator, PlatformTransactionManager {
        private final Scope scope = new Scope(1, WORKSPACE, 2, "editor", false);
        private final ObjectMapper json = new ObjectMapper();
        private final ContentTasks tasks;
        private Set<String> taskDomains = Set.of(TARGET_DOMAIN);
        private boolean editor = true;
        private boolean transaction;
        private int calls;
        private int creates;
        private Runnable duringGeneration = () -> {};
        private Draft draft;
        private Row task = new Row(3, "GAP", "构拟退款任务", "OPEN",
                """
                {"target":{"type":"RULE","topic":"commerce","domain":"domain.payment"}}
                """, null, 1);
        private CommandReceipt receipt;

        Fixture() {
            var saves = new DraftSaves(this, this, null, null, this, json, this);
            tasks = new ContentTasks(saves, null, this, this, null, this, null, json);
        }

        ContentTasks.Detail generate() {
            return tasks.generate(CALLER, WORKSPACE, task.id(), COMMAND, REQUEST);
        }

        @Override public boolean live() { return true; }

        @Override
        public Permission check(DraftCaller caller, Scope local, Use use) {
            assertFalse(transaction);
            assertEquals(CALLER, caller);
            assertEquals(scope, local);
            if (use == Use.DRAFT) return editor ? Permission.full() : Permission.denied(Decision.FORBIDDEN);
            return new Permission(Decision.ALLOWED, taskDomains);
        }

        @Override public boolean enabled() { return true; }

        @Override
        public Candidate generate(DraftCaller caller, Request request) {
            assertFalse(transaction);
            calls++;
            duringGeneration.run();
            return new Candidate("构拟说明", "仅供验证", Map.of("condition", "已付款", "decision", "核对渠道余额",
                    "counterexample", "处理中仍占额"), "fixture", "fixture-digest");
        }

        @Override public TransactionStatus getTransaction(TransactionDefinition definition) {
            assertFalse(transaction);
            transaction = true;
            return new SimpleTransactionStatus(true);
        }
        @Override public void commit(TransactionStatus status) { transaction = false; }
        @Override public void rollback(TransactionStatus status) { transaction = false; }

        @Override public Scope resolve(byte[] issuer, byte[] subject, String workspace, boolean liveAccess) { return scope; }
        @Override public long snapshotEpoch() { return 9; }
        @Override public long currentEpoch() { return 9; }
        @Override public String classificationCatalog(Scope scope) {
            return """
                    {"topics":{"commerce":{"domains":{"domain.payment":{}}}}}
                    """;
        }
        @Override public List<Draft> drafts(Scope scope) { return List.of(); }
        @Override public Draft draft(Scope scope, String id) { return draft; }
        @Override public List<Image> images(Scope scope, String id) { return List.of(); }
        @Override public Binary image(Scope scope, String id, String asset) { return null; }
        @Override public long lockEpoch() { return 9; }
        @Override public Long visibleBase(Scope scope, Base base, String type) { return null; }
        @Override public boolean exists(Scope scope, String id) { return draft != null; }
        @Override public int create(Scope scope, String id, Long base, Long release, Base authority, String payload) {
            assertTrue(transaction);
            creates++;
            draft = new Draft(id, 1, payload, "RULE", null, null, null, false);
            return 1;
        }
        @Override public int advance(Scope scope, String id, long revision, String payload) { return 0; }
        @Override public int audit(Scope scope, String id, String result) { return 1; }
        @Override public ImageState imageState(Scope scope, String id, String asset) { return null; }
        @Override public int addImage(Scope scope, String id, Image image, byte[] digest, byte[] bytes) { return 0; }
        @Override public int supersedeImage(Scope scope, String id, String replaced, String asset) { return 0; }
        @Override public int auditImage(Scope scope, String id, String asset, String replaced) { return 0; }

        @Override public List<Row> latest(TaskScope access) { return List.of(); }
        @Override public Row task(TaskScope access, long id) {
            return access.allows(TARGET_DOMAIN) && task.id() == id ? task : null;
        }
        @Override public List<Row> batch(TaskScope access, String batch) { return List.of(); }
        @Override public int create(NewTask input) { return 0; }
        @Override public int change(TaskScope access, Row next, long expected) {
            assertTrue(transaction);
            assertTrue(access.allows(TARGET_DOMAIN));
            assertEquals(task.revision(), expected);
            task = next;
            return 1;
        }
        @Override public CommandReceipt command(TaskScope access, String action, String command) { return receipt; }
        @Override public int audit(TaskScope access, String action, String command, byte[] digest,
                                  String target, String result, String details) {
            receipt = new CommandReceipt(DraftExchange.hex(digest), result);
            return 1;
        }
        @Override public List<History> history(TaskScope access, String target) { return List.of(); }
    }
}
