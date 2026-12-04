package bizatlas.v2.reconciliation;

import bizatlas.contract.error.ValidationException;
import bizatlas.v2.reconciliation.ReconciliationStore.DispatchShard;

import java.net.URI;

import com.xxl.job.core.context.XxlJobHelper;
import com.xxl.job.core.executor.impl.XxlJobSpringExecutor;
import com.xxl.job.core.handler.annotation.XxlJob;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.ObjectMapper;

/** 调度入口复用同一业务执行器。没有收到真实确认或提交回执时让调度记录失败。 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "bizatlas.reconciliation.scheduled", havingValue = "true")
class ReconciliationScheduler {
    private static final String EXECUTOR = "bizatlas-v2-projection-reconciliation";
    private final ReconciliationStore store;
    private final ObjectMapper json = new ObjectMapper();

    ReconciliationScheduler(ReconciliationStore store) {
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

    /** 单次处理一条可领取消息，成功回执代表消息已获确认或当前无可领取请求。 */
    @XxlJob("referenceReconciliationDispatch")
    public void dispatch() throws Exception {
        var shard = new DispatchShard(XxlJobHelper.getShardIndex(), XxlJobHelper.getShardTotal());
        XxlJobHelper.log("对账投递分片 {}/{}", shard.index(), shard.total());
        String result = ReferenceReconciliation.dispatch(store, json, shard);
        String receipt = result == null ? "无可领取对账请求" : "已确认事件 " + result;
        XxlJobHelper.handleSuccess("分片 " + shard.index() + "/" + shard.total() + " " + receipt);
    }

    /** 仅在业务与 Inbox 已提交后确认消息，随后回报本批实际处理数。 */
    @XxlJob("referenceReconciliationConsume")
    public void consume() throws Exception {
        int count = ReferenceReconciliation.consume(store, json);
        XxlJobHelper.handleSuccess("已确认事件数 " + count);
    }
}
