package bizatlas.v2.reconciliation;

import bizatlas.contract.error.SystemException;

import bizatlas.contract.error.ValidationException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.apache.rocketmq.client.consumer.DefaultLitePullConsumer;
import org.apache.rocketmq.client.producer.DefaultMQProducer;
import org.apache.rocketmq.client.producer.SendStatus;
import org.apache.rocketmq.common.consumer.ConsumeFromWhere;
import org.apache.rocketmq.common.message.Message;
import org.apache.rocketmq.common.message.MessageExt;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import tools.jackson.core.JacksonException;
import bizatlas.v2.contracts.EventSchema;
import bizatlas.v2.contracts.GovernanceBatchConsumer;
import bizatlas.v2.reconciliation.ReconciliationStore.DispatchShard;
import tools.jackson.databind.ObjectMapper;

/** 搜索对账支持独立命令和任务调度。两种入口复用同一租约及消息回执。 */
@SpringBootApplication
public class ReferenceReconciliation {
    private static final String TOPIC = "bizatlas_v2_reference_reconciliation";
    private static final String PRODUCER = "bizatlas_v2_projection_outbox";
    private static final String CONSUMER = "bizatlas_v2_projection_reconciliation";
    private static final Map<String, Integer> COMMAND_ARGUMENTS = Map.ofEntries(
            Map.entry("enqueue", 3),
            Map.entry("dispatch", 1),
            Map.entry("consume", 1),
            Map.entry("serve", 1),
            Map.entry("status", 2),
            Map.entry("replay", 4),
            Map.entry("failures", 1),
            Map.entry("check", 2),
            Map.entry("control", 5),
            Map.entry("check-current", 1),
            Map.entry("recheck", 7));

    /** 即时对账走搜索只读路径。状态命令只连接隔离 V2 专用库。 */
    public static void main(String[] args) throws Exception {
        if (args.length == 0 || args.length != COMMAND_ARGUMENTS.getOrDefault(args[0], 0)) {
            throw new IllegalArgumentException("参数为 enqueue <request-id> <snapshot>、dispatch、consume、serve、"
                    + "status <request-id>、replay <request-id> <command-id> <reason>、failures、check <snapshot>、check-current、"
                    + "recheck <命令号> <事件号> <起始秒> <结束秒> <操作人> <理由> 或 control <request-id> <command-id> <pause|resume|cancel> <reason>");
        }
        var json = new ObjectMapper();
        if ("check".equals(args[0])) {
            var reference = snapshot(json, UUID.randomUUID().toString(), args[1]);
            var counts = new SearchReconciliation(json).check(reference);
            System.out.println(json.writeValueAsString(new SearchReceipt(reference.releaseNo(), reference.sourceSha256(),
                    reference.expectedModules(), counts.total(), counts.matching())));
            return;
        }
        var jdbc = SearchReconciliation.required("BIZATLAS_V2_RECONCILIATION_JDBC_URL");
        if (!jdbc.matches("jdbc:mysql://(127\\.0\\.0\\.1|host\\.docker\\.internal):[0-9]{1,5}/bizatlas_v2_reconciliation[a-z0-9_]*(\\?connectionTimeZone=UTC)?")) {
            throw new ValidationException(TaskErrorCode.DATABASE_NOT_ISOLATED);
        }
        var app = new SpringApplication(ReferenceReconciliation.class);
        app.setWebApplicationType(WebApplicationType.NONE);
        if ("serve".equals(args[0])) {
            app.run("--spring.datasource.url=" + jdbc, "--bizatlas.reconciliation.scheduled=true");
            return;
        }
        if ("check-current".equals(args[0])) {
            try (var context = app.run("--spring.datasource.url=" + jdbc, "--spring.flyway.enabled=false")) {
                var head = context.getBean(PublicationChecks.class).current();
                var counts = new SearchReconciliation(json).publication(head);
                System.out.println(json.writeValueAsString(Map.of("head", head, "counts", counts)));
                if (!counts.matches(head)) throw new SystemException(TaskErrorCode.SCHEDULED_DIVERGENCE);
            }
            return;
        }
        try (var context = app.run("--spring.datasource.url=" + jdbc)) {
            var store = context.getBean(ReconciliationStore.class);
            switch (args[0]) {
                case "recheck" -> {
                    var command = new PublicationChecks.Recheck(args[1], args[2], Long.parseLong(args[3]),
                            Long.parseLong(args[4]), args[5], args[6]);
                    System.out.println(context.getBean(PublicationChecks.class).recheck(command, Instant.now()));
                }
                case "enqueue" -> {
                    var request = snapshot(json, args[1], args[2]);
                    store.enqueue(request);
                    System.out.println(request.requestId());
                }
                case "dispatch" -> {
                    var published = dispatch(store, json, DispatchShard.ALL);
                    if (published != null) {
                        System.out.println(published);
                    }
                }
                case "consume" -> System.out.println(consume(store, json));
                case "status" -> System.out.println(json.writeValueAsString(store.delivery(args[1])));
                case "replay" -> System.out.println(json.writeValueAsString(store.replay(args[1], args[2], args[3])));
                case "control" -> System.out.println(json.writeValueAsString(store.control(args[1], args[2], args[3], args[4])));
                case "failures" -> System.out.println(json.writeValueAsString(store.failures()));
                default -> throw new IllegalStateException();
            }
        }
    }

    static ReconciliationRequest snapshot(ObjectMapper json, String id, String path) throws IOException {
        try (var file = Files.newInputStream(Path.of(path))) {
            return ReconciliationRequest.fromSnapshot(id, json.readTree(file));
        }
    }

    private static String nameserver() {
        var address = SearchReconciliation.required("BIZATLAS_V2_ROCKETMQ_NAMESERVER");
        if (!address.matches("127\\.0\\.0\\.1:[0-9]{1,5}")) {
            throw new ValidationException(TaskErrorCode.MQ_ENDPOINT_INVALID);
        }
        return address;
    }

    private static String topic() {
        String topic = System.getenv().getOrDefault("BIZATLAS_V2_RECONCILIATION_TOPIC", TOPIC);
        if (!topic.matches(TOPIC + "(_[a-z0-9]{1,20})?")) {
            throw new ValidationException(TaskErrorCode.MQ_TOPIC_INVALID);
        }
        return topic;
    }

    /**
     * 领取持久化任务后尝试投递。Broker 确认后更新持久化状态，异常时交给原租约重试。
     * @return 对账请求标识。无可领取任务时返回 {@code null}
     */
    static String dispatch(ReconciliationStore store, ObjectMapper json, DispatchShard shard) throws Exception {
        String topic = topic();
        var producer = new DefaultMQProducer(PRODUCER + topic.substring(TOPIC.length()));
        producer.setNamesrvAddr(nameserver());
        producer.setVipChannelEnabled(false);
        producer.setRetryTimesWhenSendFailed(0);
        return dispatch(store, json, producer, topic, shard);
    }

    static String dispatch(ReconciliationStore store, ObjectMapper json, DefaultMQProducer producer, String topic,
                           DispatchShard shard) throws Exception {
        var claimed = store.claim(shard);
        if (claimed == null) {
            return null;
        }
        try {
            var request = store.request(claimed);
            byte[] payload = json.writeValueAsBytes(request);
            EventSchema.RECONCILIATION.read(json, payload);
            producer.start();
            var event = new Message(topic, EventSchema.RECONCILIATION.type(), request.requestId(), payload);
            var confirmation = producer.send(event, 2200);
            if (confirmation.getSendStatus() != SendStatus.SEND_OK) {
                throw new SystemException(TaskErrorCode.BROKER_CONFIRMATION_MISSING);
            }
            store.confirm(claimed);
            return request.requestId();
        } catch (Exception unavailable) {
            try {
                store.postpone(claimed);
            } catch (RuntimeException postponeFailed) {
                // 重试状态无法落库时仍可依靠租约到期恢复，调用方保留首次投递失败作为主因。
                unavailable.addSuppressed(postponeFailed);
            }
            throw unavailable;
        } finally {
            producer.shutdown();
        }
    }

    /**
     * 对账数据不匹配和格式错误按原因登记死信。执行依赖失败继续抛出，让当前批次保留重试机会。
     * @return 已持久化处理结果且收到 Broker 位点确认的消息数
     */
    static int consume(ReconciliationStore store, ObjectMapper json) throws Exception {
        return consumeReport(store, json).acknowledged();
    }

    /** 调度回执同时记录正常确认数及持久化的差异，依赖异常仍中断当前批次。 */
    static Consumption consumeReport(ReconciliationStore store, ObjectMapper json) throws Exception {
        var search = new SearchReconciliation(json);
        String topic = topic();
        var consumer = new DefaultLitePullConsumer(CONSUMER + topic.substring(TOPIC.length()));
        consumer.setNamesrvAddr(nameserver());
        consumer.setVipChannelEnabled(false);
        consumer.setConsumeFromWhere(ConsumeFromWhere.CONSUME_FROM_FIRST_OFFSET);
        consumer.setAutoCommit(false);
        consumer.setPullBatchSize(4);
        consumer.subscribe(topic, "*");
        try {
            return consumeBatchReport(consumer, store, json, search::check);
        } finally {
            consumer.shutdown();
        }
    }

    static int consumeBatch(DefaultLitePullConsumer consumer, ReconciliationStore store, ObjectMapper json,
                            ProjectionCheck search) throws Exception {
        return consumeBatchReport(consumer, store, json, search).acknowledged();
    }

    static Consumption consumeBatchReport(DefaultLitePullConsumer consumer, ReconciliationStore store, ObjectMapper json,
                                          ProjectionCheck search) throws Exception {
        var divergent = new AtomicInteger();
        int acknowledged = GovernanceBatchConsumer.run(consumer, 1, event -> {
            if (reconcile(store, json, search, event)) divergent.incrementAndGet();
        }, receipt -> {});
        return new Consumption(acknowledged, divergent.get());
    }

    /** 坏消息先入死信。正常请求的差异与业务回执一并保存，然后才允许确认位点。 */
    private static boolean reconcile(ReconciliationStore store, ObjectMapper json, ProjectionCheck search, MessageExt event)
            throws IOException, InterruptedException {
        ReconciliationRequest request;
        try {
            request = decode(json, event);
        } catch (JacksonException | IllegalArgumentException malformed) {
            store.deadLetter(DeadLetter.from(event, DeadLetter.MALFORMED));
            return true;
        }
        try {
            if (!store.shouldReconcile(request)) {
                return false;
            }
            var counts = search.check(request);
            store.complete(request, counts);
            return counts.total() != request.expectedModules() || counts.matching() != request.expectedModules();
        } catch (ReconciliationStore.RequestMismatch mismatch) {
            store.deadLetter(DeadLetter.from(event, DeadLetter.MISMATCH));
            return true;
        }
    }

    record Consumption(int acknowledged, int divergent) {}

    @FunctionalInterface
    interface ProjectionCheck {
        ReconciliationStore.ProjectionCounts check(ReconciliationRequest request) throws IOException, InterruptedException;
    }

    private static ReconciliationRequest decode(ObjectMapper json, MessageExt event) {
        if (!EventSchema.RECONCILIATION.type().equals(event.getTags())) {
            throw new ValidationException(TaskErrorCode.MQ_BODY_INVALID);
        }
        var body = EventSchema.RECONCILIATION.read(json, event.getBody());
        var request = json.treeToValue(body, ReconciliationRequest.class);
        if (!request.requestId().equals(event.getKeys())) {
            throw new ValidationException(TaskErrorCode.MQ_KEY_INVALID);
        }
        return request;
    }

    private record SearchReceipt(long sequence, String sourceSha256, int expected, int indexed, int matched) {}
}
