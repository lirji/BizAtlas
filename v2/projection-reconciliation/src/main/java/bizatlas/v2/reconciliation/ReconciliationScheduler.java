package bizatlas.v2.reconciliation;

import bizatlas.contract.error.InfrastructureException;
import bizatlas.contract.error.SystemException;
import bizatlas.contract.error.ValidationException;
import bizatlas.v2.reconciliation.ReconciliationStore.DispatchShard;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.Callable;

import com.xxl.job.core.context.XxlJobHelper;
import com.xxl.job.core.executor.impl.XxlJobSpringExecutor;
import com.xxl.job.core.handler.annotation.XxlJob;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.ObjectMapper;

/** 对账投递、消费及失败语义由现有执行器统一处理。 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "bizatlas.reconciliation.scheduled", havingValue = "true")
class ReconciliationScheduler {
    private static final String EXECUTOR = "bizatlas-v2-projection-reconciliation";
    private static final String LEGACY_PARAMETER = "daily-r81";
    private static final long DAILY_WINDOW_SECONDS = Duration.ofMinutes(15).toSeconds();
    private static final String DAILY_SNAPSHOT = "/run/bizatlas/catalog.json";
    private final ReconciliationStore store;
    private final PublicationChecks publications;
    private final ObjectMapper json = new ObjectMapper();

    ReconciliationScheduler(ReconciliationStore store, PublicationChecks publications) {
        this.publications = publications;
        this.store = store;
    }

    /** 调度中心与执行器在隔离运行空间共享回环，执行器端口交由运行环境限制。 */
    @Bean
    XxlJobSpringExecutor reconciliationExecutor() {
        var admin = URI.create(SearchReconciliation.required("BIZATLAS_V2_XXL_ADMIN_ORIGIN"));
        if (!"http".equals(admin.getScheme()) || !"127.0.0.1".equals(admin.getHost()) || admin.getRawUserInfo() != null
                || admin.getQuery() != null || admin.getFragment() != null || !validPort(admin.getPort())) {
            throw new ValidationException(TaskErrorCode.SCHEDULER_ENDPOINT_INVALID);
        }
        int port = Integer.parseInt(SearchReconciliation.required("BIZATLAS_V2_XXL_EXECUTOR_PORT"));
        if (!validPort(port)) {
            throw new ValidationException(TaskErrorCode.EXECUTOR_PORT_INVALID);
        }
        var executor = new XxlJobSpringExecutor();
        executor.setAdminAddresses(admin.toString());
        executor.setAppname(EXECUTOR);
        executor.setIp("127.0.0.1");
        executor.setPort(port);
        executor.setAccessToken(SearchReconciliation.required("BIZATLAS_V2_XXL_ACCESS_TOKEN"));
        executor.setLogPath(SearchReconciliation.required("BIZATLAS_V2_XXL_LOG_PATH"));
        executor.setLogRetentionDays(7);
        // 生产执行路径只使用随制品交付的处理器，调度后台不能替换为运行时脚本。
        executor.setGlueEnabled(false);
        return executor;
    }

    private static boolean validPort(int port) {
        return port >= 1 && port <= 65535;
    }

    /** 日常触发固定权威指针。原生检查独立登记，旧模块队列继续按原分片投递。 */
    @XxlJob("referenceReconciliationDispatch")
    public void dispatch() {
        execute(() -> dispatch(new DispatchShard(XxlJobHelper.getShardIndex(), XxlJobHelper.getShardTotal()),
                dailyMode(XxlJobHelper.getJobParam())));
    }

    private String dispatch(DispatchShard shard, boolean daily) throws Exception {
        return both(() -> {
            if (!daily) return "";
            var now = Instant.now();
            var head = publications.current();
            if (head.eventId() == null) {
                var request = ReferenceReconciliation.snapshot(json, dailyRequestId(now, head), DAILY_SNAPSHOT);
                if (request.releaseNo() != head.releaseNo()) throw new ValidationException(TaskErrorCode.SCHEDULED_INPUT_INVALID);
                store.enqueue(request);
            } else {
                publications.schedule(head, now);
            }
            return "已登记 R" + head.releaseNo() + " ";
        }, () -> {
            String published = ReferenceReconciliation.dispatch(store, json, shard);
            return "分片 " + shard.index() + "/" + shard.total() + (published == null
                    ? " 无可领取对账请求" : " 已确认事件 " + published);
        });
    }

    /** 消费结果持久化并确认位点后，差异和死信按失败回报给调度中心。 */
    @XxlJob("referenceReconciliationConsume")
    public void consume() {
        execute(() -> both(() -> publications.runOne(new SearchReconciliation(json)::publication), () -> {
            var batch = ReferenceReconciliation.consumeReport(store, json);
            if (batch.divergent() > 0) {
                throw new SystemException(TaskErrorCode.SCHEDULED_DIVERGENCE);
            }
            return " 已确认事件数 " + batch.acknowledged();
        }));
    }

    /** 原生检查与历史 MQ 各自提交。前者故障仍推进旧队列，任何一路失败均向调度中心报告。 */
    static String both(Callable<String> current, Callable<String> legacy) throws Exception {
        String result;
        try {
            result = current.call();
        } catch (InterruptedException interrupted) {
            throw interrupted;
        } catch (Exception failure) {
            try {
                legacy.call();
            } catch (Exception second) {
                if (second instanceof InterruptedException) Thread.currentThread().interrupt();
                failure.addSuppressed(second);
            }
            throw failure;
        }
        return result + legacy.call();
    }

    static boolean dailyMode(String parameter) {
        if (parameter == null || parameter.isBlank()) return false;
        if (!"daily-current".equals(parameter) && !LEGACY_PARAMETER.equals(parameter)) {
            throw new ValidationException(TaskErrorCode.SCHEDULED_INPUT_INVALID);
        }
        return true;
    }

    static String dailyRequestId(Instant instant, PublicationHead head) {
        long slot = Math.floorDiv(instant.getEpochSecond(), DAILY_WINDOW_SECONDS);
        String key = "catalog:" + head.manifestId() + ":" + head.releaseNo() + ":" + head.headEpoch() + ":" + slot;
        return UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.US_ASCII)).toString();
    }

    private static void execute(Callable<String> run) {
        try {
            XxlJobHelper.handleSuccess(run.call());
        } catch (Exception failure) {
            if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
            var code = safeFailure(failure);
            // XXL 的任务日志和 Admin 回调不包含下游异常消息及堆栈。
            XxlJobHelper.log("对账作业失败 · 错误={}", code);
            XxlJobHelper.handleFail(code);
        }
    }

    static String safeFailure(Exception failure) {
        return switch (failure) {
            case ValidationException invalid -> invalid.error().code();
            case SystemException system -> system.error().code();
            case InfrastructureException infrastructure -> infrastructure.error().code();
            case InterruptedException ignored -> TaskErrorCode.SCHEDULED_INTERRUPTED.code();
            default -> TaskErrorCode.SCHEDULED_FAILED.code();
        };
    }
}
