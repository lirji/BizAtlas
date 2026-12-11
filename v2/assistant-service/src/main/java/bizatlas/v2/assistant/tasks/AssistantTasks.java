package bizatlas.v2.assistant.tasks;

import java.io.IOException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Semaphore;

import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import bizatlas.contract.error.BusinessException;
import bizatlas.v2.assistant.AssistantTaskTools;
import bizatlas.v2.assistant.AssistantTaskTools.Kind;
import bizatlas.v2.assistant.ReferenceAssistant;
import bizatlas.v2.assistant.history.AssistantHistoryReads;
import bizatlas.v2.assistant.history.AssistantHistoryReads.TaskOwner;
import bizatlas.v2.assistant.tasks.AssistantTaskSql.Row;

/**
 * Assistant 私有参考任务的持久化用例。已签入本人每次推进一个精确只读步骤，所有上下文采用当前权限，
 * 数据库只存指针及计数回执，因此接续无需保存访问令牌、对话或权威正文。
 */
final class AssistantTasks {
    private static final int LEASE_SECONDS = 30;
    private static final int TRANSACTION_SECONDS = 4;
    private static final int LIFETIME_HOURS = 24;
    private static final int MAX_ATTEMPTS = 3;
    private static final int MAX_ACTIVE_TOOLS = 2;
    private static final int FIRST_EXACT_STEP = 0;
    private static final int SECOND_EXACT_STEP = 1;
    private static final int GRAPH_STEP = 2;

    private final AssistantTaskSql tasks;
    private final AssistantHistoryReads authority;
    private final TransactionTemplate transaction;
    private final Semaphore toolSlots = new Semaphore(MAX_ACTIVE_TOOLS);

    AssistantTasks(AssistantTaskSql tasks, AssistantHistoryReads authority, PlatformTransactionManager manager) {
        this.tasks = tasks;
        this.authority = authority;
        this.transaction = new TransactionTemplate(manager);
        this.transaction.setTimeout(TRANSACTION_SECONDS);
    }

    /** 能力探测也走权威本人，避免只有客户端开关或 JWT 权限时展示私有任务。 */
    void confirmOwner(String token) throws IOException, InterruptedException {
        authority.taskOwner(token);
    }

    /** 同一 UUID 只允许重放相同的发行及结构化计划。 */
    View create(String id, Plan plan, String token) throws IOException, InterruptedException {
        var owner = authority.taskOwner(token);
        authority.verifyTaskSources(owner, plan.sequence(), plan.references(), token);
        transaction.executeWithoutResult(ignored -> {
            tasks.create(owner, id, plan, LIFETIME_HOURS);
            var current = required(tasks.lock(owner, id));
            if (!plan.equals(plan(current))) throw reject(AssistantTaskErrorCode.TASK_CONFLICT);
        });
        return checkedView(owner, id, token);
    }

    /** 从数据库读取检查点，并在返回前重验所有精确来源。 */
    View get(String id, String token) throws IOException, InterruptedException {
        return checkedView(authority.taskOwner(token), id, token);
    }

    /** 控制命令用已知修订作为幂等围栏。遇到冲突时重新读取即可判断上一次操作是否生效。 */
    View command(String id, long expected, Command command, String token) throws IOException, InterruptedException {
        var owner = authority.taskOwner(token);
        var current = required(tasks.find(owner, id));
        verify(owner, current, token);
        expectRevision(current, expected);
        if (command == Command.ADVANCE) {
            advance(owner, current, token);
        } else {
            control(owner, current, command);
        }
        return checkedView(owner, id, token);
    }

    /** 取消在任务行锁下使未完成任务终止。同一 UUID 不会重用，失权后无需读取新修订也能请求停止。 */
    void cancel(String id, String token) throws IOException, InterruptedException {
        var owner = authority.taskOwner(token);
        transaction.executeWithoutResult(ignored -> {
            var current = required(tasks.lock(owner, id));
            var status = State.parse(current.status());
            if (status == State.COMPLETED) throw reject(AssistantTaskErrorCode.TASK_CONFLICT);
            if (status != State.CANCELLED) requireUpdate(tasks.control(owner, current, State.CANCELLED.code, false));
        });
    }

    private void control(TaskOwner owner, Row current, Command command) {
        var status = State.parse(current.status());
        State target = switch (command) {
            case PAUSE -> {
                if (status != State.READY && status != State.RUNNING) throw reject(AssistantTaskErrorCode.TASK_CONFLICT);
                yield State.PAUSED;
            }
            case RESUME -> {
                if (status != State.PAUSED) throw reject(AssistantTaskErrorCode.TASK_CONFLICT);
                attemptsLeft(current);
                yield State.READY;
            }
            default -> throw reject(AssistantTaskErrorCode.TASK_CONFLICT);
        };
        // 控制命令递增修订，暂停或取消期间已经发出的只读请求可退出，但其回执不能再被提交。
        requireUpdate(tasks.control(owner, current, target.code, true));
    }

    private void advance(TaskOwner owner, Row current, String token) throws IOException, InterruptedException {
        var status = State.parse(current.status());
        boolean recoverable = (status == State.RUNNING && !current.leaseLive())
                || (status == State.FAILED && AssistantTaskErrorCode.UNAVAILABLE.code().equals(current.failureCode()));
        if (status != State.READY && !recoverable) throw reject(AssistantTaskErrorCode.TASK_CONFLICT);
        attemptsLeft(current);
        if (!toolSlots.tryAcquire()) throw reject(AssistantTaskErrorCode.BUSY);
        try {
            var claimed = transaction.execute(ignored -> {
                requireUpdate(tasks.claim(owner, current, LEASE_SECONDS));
                return required(tasks.lock(owner, current.id()));
            });
            // 工具 I/O 在事务外。成功回执和步骤推进在同一次短事务中提交，旧领取无法覆盖新领取。
            var result = execute(claimed, token);
            verify(owner, claimed, token);
            transaction.executeWithoutResult(ignored -> finish(owner, claimed, result));
        } finally {
            toolSlots.release();
        }
    }

    private static AssistantTaskTools.Result execute(Row current, String token) throws InterruptedException {
        return switch (current.nextStep()) {
            case FIRST_EXACT_STEP -> AssistantTaskTools.read(Kind.EXACT, current.releaseSequence(), current.sourceRef(), null, token);
            case SECOND_EXACT_STEP -> AssistantTaskTools.read(Kind.EXACT, current.releaseSequence(), current.targetRef(), null, token);
            case GRAPH_STEP -> AssistantTaskTools.read(Kind.GRAPH, current.releaseSequence(), current.sourceRef(), current.targetRef(), token);
            default -> throw reject(AssistantTaskErrorCode.TASK_CONFLICT);
        };
    }

    private void finish(TaskOwner owner, Row claimed, AssistantTaskTools.Result result) {
        if (result.failure() != null) {
            var failure = switch (result.failure()) {
                case MISSING -> AssistantTaskErrorCode.EVIDENCE_MISSING;
                case FORBIDDEN -> AssistantTaskErrorCode.FORBIDDEN;
                case UNAVAILABLE -> AssistantTaskErrorCode.UNAVAILABLE;
            };
            tasks.finish(owner, claimed, State.FAILED.code, claimed.nextStep(), claimed.attempts(), failure.code());
            return;
        }
        int next = claimed.nextStep() + 1;
        var status = next == steps(claimed).size() ? State.COMPLETED : State.READY;
        if (tasks.finish(owner, claimed, status.code, next, 0, null) == 1) {
            tasks.saveReceipt(owner, claimed, result.count(), result.pathFingerprint());
        }
    }

    private View checkedView(TaskOwner owner, String id, String token) throws IOException, InterruptedException {
        var snapshot = transaction.execute(ignored -> {
            var row = required(tasks.find(owner, id));
            return new Snapshot(row, tasks.receipts(owner, id));
        });
        verify(owner, snapshot.row(), token);
        recheckGraph(owner, snapshot, token);
        var row = snapshot.row();
        var plan = steps(row);
        var receipts = snapshot.receipts().stream().map(receipt -> new Receipt(receipt.stepIndex(),
                plan.get(receipt.stepIndex()).tool(), receipt.resultCount(), receipt.recordedAt().toInstant(ZoneOffset.UTC))).toList();
        var status = State.parse(row.status());
        boolean recoverable = !row.expired() && row.attempts() < MAX_ATTEMPTS
                && (status == State.RUNNING && !row.leaseLive()
                || status == State.FAILED && AssistantTaskErrorCode.UNAVAILABLE.code().equals(row.failureCode()));
        boolean exhausted = row.attempts() >= MAX_ATTEMPTS && (status == State.RUNNING && !row.leaseLive()
                || status == State.FAILED && AssistantTaskErrorCode.UNAVAILABLE.code().equals(row.failureCode()));
        boolean expiredWork = row.expired() && status != State.COMPLETED && status != State.CANCELLED;
        String publicState = expiredWork ? State.EXPIRED.code : exhausted ? State.FAILED.code : status.code;
        String failure = exhausted ? AssistantTaskErrorCode.ATTEMPTS_EXHAUSTED.code() : row.failureCode();
        return new View(row.id(), row.releaseSequence(), row.revision(), publicState,
                row.nextStep(), row.attempts(), recoverable, failure, plan, receipts);
    }

    private void verify(TaskOwner owner, Row current, String token) throws IOException, InterruptedException {
        authority.verifyTaskSources(owner, current.releaseSequence(), plan(current).references(), token);
    }

    /** 权威策略变化后只复验原有向路径。普通知识回执已由当前精确引用核对覆盖。 */
    private void recheckGraph(TaskOwner owner, Snapshot snapshot, String token) throws IOException, InterruptedException {
        var previous = snapshot.receipts().stream()
                .filter(receipt -> receipt.pathFingerprint() != null && receipt.policyEpoch() != owner.policyEpoch())
                .findFirst();
        if (previous.isEmpty()) return;
        if (!toolSlots.tryAcquire()) throw reject(AssistantTaskErrorCode.BUSY);
        try {
            var row = snapshot.row();
            var checked = AssistantTaskTools.read(Kind.GRAPH, row.releaseSequence(), row.sourceRef(), row.targetRef(), token);
            if (checked.failure() == AssistantTaskTools.Failure.UNAVAILABLE) throw reject(AssistantTaskErrorCode.UNAVAILABLE);
            if (!previous.get().pathFingerprint().equals(checked.pathFingerprint())) throw reject(AssistantTaskErrorCode.SOURCE_CHANGED);
            verify(owner, row, token);
        } finally {
            toolSlots.release();
        }
    }

    private static void expectRevision(Row row, long expected) {
        if (row.expired() || row.revision() != expected) throw reject(AssistantTaskErrorCode.TASK_CONFLICT);
    }

    private static void attemptsLeft(Row row) {
        if (row.attempts() >= MAX_ATTEMPTS) throw reject(AssistantTaskErrorCode.ATTEMPTS_EXHAUSTED);
    }

    private static Row required(Row row) {
        if (row == null) throw reject(AssistantTaskErrorCode.NOT_FOUND);
        return row;
    }

    private static void requireUpdate(int rows) {
        if (rows != 1) throw reject(AssistantTaskErrorCode.TASK_CONFLICT);
    }

    private static Plan plan(Row row) {
        return new Plan(row.releaseSequence(), row.sourceRef(), row.targetRef());
    }

    private static List<Step> steps(Row row) {
        var first = new Step(FIRST_EXACT_STEP, Kind.EXACT.code(), List.of(row.sourceRef()));
        if (row.targetRef() == null) return List.of(first);
        return List.of(first, new Step(SECOND_EXACT_STEP, Kind.EXACT.code(), List.of(row.targetRef())),
                new Step(GRAPH_STEP, Kind.GRAPH.code(), List.of(row.sourceRef(), row.targetRef())));
    }

    static BusinessException reject(AssistantTaskErrorCode error) {
        return new BusinessException(error);
    }

    /** 方向及引用由调用者给定，任务计划有界并由助手生成。 */
    record Plan(long sequence, String source, String target) {
        Plan {
            if (!ReferenceAssistant.validExactNumber(Long.toString(sequence)) || !AssistantTaskTools.exactReference(source)
                    || target != null && (!AssistantTaskTools.exactReference(target) || Objects.equals(source, target))) {
                throw reject(AssistantTaskErrorCode.INPUT_INVALID);
            }
        }

        List<String> references() {
            return target == null ? List.of(source) : List.of(source, target);
        }
    }

    enum Command {
        ADVANCE, PAUSE, RESUME;

        static Command parse(String action) {
            return switch (action) {
                case "advance" -> ADVANCE;
                case "pause" -> PAUSE;
                case "resume" -> RESUME;
                default -> throw reject(AssistantTaskErrorCode.INPUT_INVALID);
            };
        }
    }

    /** 数据库和 HTTP 使用稳定编码，EXPIRED 由数据库时钟对应的当前状态派生。 */
    private enum State {
        READY("READY"), RUNNING("RUNNING"), PAUSED("PAUSED"), COMPLETED("COMPLETED"),
        CANCELLED("CANCELLED"), FAILED("FAILED"), EXPIRED("EXPIRED");

        private final String code;

        State(String code) {
            this.code = code;
        }

        static State parse(String code) {
            for (var item : values()) {
                if (item.code.equals(code)) return item;
            }
            throw reject(AssistantTaskErrorCode.UNAVAILABLE);
        }
    }

    private record Snapshot(Row row, List<AssistantTaskSql.ReceiptRow> receipts) {}
    record Step(int index, String tool, List<String> references) {}
    record Receipt(int index, String tool, int resultCount, Instant recordedAt) {}
    record View(String id, long sequence, long revision, String status, int nextStep, int attempts, boolean recoverable,
                String failureCode, List<Step> steps, List<Receipt> receipts) {}
}
