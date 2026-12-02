package bizatlas.v2.reconciliation;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;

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
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;

/** 搜索对账支持独立命令和任务调度。两种入口复用同一租约及消息回执。 */
@SpringBootApplication
public class ReferenceReconciliation {
    private static final String TOPIC = "bizatlas_v2_reference_reconciliation";
    private static final String PRODUCER = "bizatlas_v2_projection_outbox";
    private static final String CONSUMER = "bizatlas_v2_projection_reconciliation";
    private static final int EVENT_LIMIT_BYTES = 1024;
    private static final Map<String, Integer> COMMAND_ARGUMENTS = Map.of(
            "enqueue", 3, "dispatch", 1, "consume", 1, "serve", 1, "status", 2, "replay", 4, "failures", 1, "check", 2, "control", 5);

    /** 即时对账走搜索只读路径。状态命令只连接隔离 V2 专用库。 */
    public static void main(String[] args) throws Exception {
        if (args.length == 0 || args.length != COMMAND_ARGUMENTS.getOrDefault(args[0], 0)) {
            throw new IllegalArgumentException("参数为 enqueue <request-id> <snapshot>、dispatch、consume、serve、"
                    + "status <request-id>、replay <request-id> <command-id> <reason>、failures、check <snapshot> 或 "
                    + "control <request-id> <command-id> <pause|resume|cancel> <reason>");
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
            throw new IllegalArgumentException("对账数据源须为本机独立 V2 库");
        }
        var app = new SpringApplication(ReferenceReconciliation.class);
        app.setWebApplicationType(WebApplicationType.NONE);
        if ("serve".equals(args[0])) {
            app.run("--spring.datasource.url=" + jdbc, "--bizatlas.reconciliation.scheduled=true");
            return;
        }
        try (var context = app.run("--spring.datasource.url=" + jdbc)) {
            var store = context.getBean(ReconciliationStore.class);
            switch (args[0]) {
                case "enqueue" -> {
                    var request = snapshot(json, args[1], args[2]);
                    store.enqueue(request);
                    System.out.println(request.requestId());
                }
                case "dispatch" -> {
                    var published = dispatch(store, json);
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

    private static ReconciliationRequest snapshot(ObjectMapper json, String id, String path) throws IOException {
        try (var file = Files.newInputStream(Path.of(path))) {
            return ReconciliationRequest.fromSnapshot(id, json.readTree(file));
        }
    }

    private static String nameserver() {
        var address = SearchReconciliation.required("BIZATLAS_V2_ROCKETMQ_NAMESERVER");
        if (!address.matches("127\\.0\\.0\\.1:[0-9]{1,5}")) {
            throw new IllegalArgumentException("对账事件演练仅使用回环消息服务");
        }
        return address;
    }

    private static String topic() {
        String topic = System.getenv().getOrDefault("BIZATLAS_V2_RECONCILIATION_TOPIC", TOPIC);
        if (!topic.matches(TOPIC + "(_[a-z0-9]{1,20})?")) {
            throw new IllegalArgumentException("对账仅接受参考主题或隔离演练后缀");
        }
        return topic;
    }

    static String dispatch(ReconciliationStore store, ObjectMapper json) throws Exception {
        String topic = topic();
        var producer = new DefaultMQProducer(PRODUCER + topic.substring(TOPIC.length()));
        producer.setNamesrvAddr(nameserver());
        producer.setVipChannelEnabled(false);
        producer.setRetryTimesWhenSendFailed(0);
        var claimed = store.claim();
        if (claimed == null) {
            return null;
        }
        try {
            producer.start();
            var request = store.request(claimed);
            var event = new Message(topic, ReconciliationRequest.EVENT_TYPE, request.requestId(), json.writeValueAsBytes(request));
            var confirmation = producer.send(event, 2200);
            if (confirmation.getSendStatus() != SendStatus.SEND_OK) {
                throw new IllegalStateException("消息服务未确认参考目录请求");
            }
            store.confirm(claimed);
            return request.requestId();
        } catch (Exception unavailable) {
            store.postpone(claimed);
            throw unavailable;
        } finally {
            producer.shutdown();
        }
    }

    static int consume(ReconciliationStore store, ObjectMapper json) throws Exception {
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
            consumer.start();
            var events = consumer.poll(5000);
            for (var event : events) {
                ReconciliationRequest request;
                try {
                    request = decode(json, event);
                } catch (JacksonException | IllegalArgumentException malformed) {
                    store.deadLetter(DeadLetter.from(event, DeadLetter.MALFORMED));
                    continue;
                }
                try {
                    if (store.shouldReconcile(request)) {
                        store.complete(request, search.check(request));
                    }
                } catch (ReconciliationStore.RequestMismatch mismatch) {
                    store.deadLetter(DeadLetter.from(event, DeadLetter.MISMATCH));
                }
            }
            consumer.commitSync();
            return events.size();
        } finally {
            consumer.shutdown();
        }
    }

    private static ReconciliationRequest decode(ObjectMapper json, MessageExt event) {
        if (!ReconciliationRequest.EVENT_TYPE.equals(event.getTags()) || event.getBody() == null
                || event.getBody().length > EVENT_LIMIT_BYTES) {
            throw new IllegalArgumentException("参考目录对账事件编码不符");
        }
        var body = json.reader().with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
                .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(event.getBody());
        if (body == null || !body.isObject() || body.size() != 4 || !body.path("requestId").isTextual()
                || !body.path("sourceSha256").isTextual() || !body.path("releaseNo").isIntegralNumber()
                || !body.path("expectedModules").isIntegralNumber()) {
            throw new IllegalArgumentException("参考目录对账事件字段不符");
        }
        var request = json.treeToValue(body, ReconciliationRequest.class);
        if (!request.requestId().equals(event.getKeys())) {
            throw new IllegalArgumentException("参考目录对账事件键不符");
        }
        return request;
    }

    private record SearchReceipt(long sequence, String sourceSha256, int expected, int indexed, int matched) {}
}
