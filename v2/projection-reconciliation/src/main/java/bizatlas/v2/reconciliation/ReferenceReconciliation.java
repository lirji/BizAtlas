package bizatlas.v2.reconciliation;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.apache.rocketmq.client.consumer.DefaultLitePullConsumer;
import org.apache.rocketmq.client.producer.DefaultMQProducer;
import org.apache.rocketmq.client.producer.SendStatus;
import org.apache.rocketmq.common.consumer.ConsumeFromWhere;
import org.apache.rocketmq.common.message.Message;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import tools.jackson.databind.ObjectMapper;

/** 搜索对账支持独立命令和任务调度。两种入口复用同一租约及消息回执。 */
@SpringBootApplication
public class ReferenceReconciliation {
    private static final String TOPIC = "bizatlas_v2_reference_reconciliation";
    private static final String PRODUCER = "bizatlas_v2_projection_outbox";
    private static final String CONSUMER = "bizatlas_v2_projection_reconciliation";
    private static final Map<String, Integer> COMMAND_ARGUMENTS = Map.of(
            "enqueue", 3, "dispatch", 1, "consume", 1, "serve", 1, "status", 2, "replay", 4);

    /** 只连接隔离 V2 专用库。每次执行最多领取一个批次。 */
    public static void main(String[] args) throws Exception {
        var jdbc = SearchReconciliation.required("BIZATLAS_V2_RECONCILIATION_JDBC_URL");
        if (!jdbc.matches("jdbc:mysql://(127\\.0\\.0\\.1|host\\.docker\\.internal):[0-9]{1,5}/bizatlas_v2_reconciliation[a-z0-9_]*(\\?connectionTimeZone=UTC)?")) {
            throw new IllegalArgumentException("对账数据源须为本机独立 V2 库");
        }
        if (args.length == 0 || args.length != COMMAND_ARGUMENTS.getOrDefault(args[0], 0)) {
            throw new IllegalArgumentException("参数为 enqueue <request-id> <snapshot>、dispatch、consume、serve、"
                    + "status <request-id> 或 replay <request-id> <command-id> <reason>");
        }
        var app = new SpringApplication(ReferenceReconciliation.class);
        app.setWebApplicationType(WebApplicationType.NONE);
        if ("serve".equals(args[0])) {
            app.run("--spring.datasource.url=" + jdbc, "--bizatlas.reconciliation.scheduled=true");
            return;
        }
        var json = new ObjectMapper();
        try (var context = app.run("--spring.datasource.url=" + jdbc)) {
            var store = context.getBean(ReconciliationStore.class);
            switch (args[0]) {
                case "enqueue" -> {
                    try (var file = Files.newInputStream(Path.of(args[2]))) {
                        var request = ReconciliationRequest.fromSnapshot(args[1], json.readTree(file));
                        store.enqueue(request);
                        System.out.println(request.requestId());
                    }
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
                default -> throw new IllegalStateException();
            }
        }
    }

    private static String nameserver() {
        var address = SearchReconciliation.required("BIZATLAS_V2_ROCKETMQ_NAMESERVER");
        if (!address.matches("127\\.0\\.0\\.1:[0-9]{1,5}")) {
            throw new IllegalArgumentException("对账事件演练仅使用回环消息服务");
        }
        return address;
    }

    static String dispatch(ReconciliationStore store, ObjectMapper json) throws Exception {
        var producer = new DefaultMQProducer(PRODUCER);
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
            var event = new Message(TOPIC, ReconciliationRequest.EVENT_TYPE, request.requestId(), json.writeValueAsBytes(request));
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
        var consumer = new DefaultLitePullConsumer(CONSUMER);
        consumer.setNamesrvAddr(nameserver());
        consumer.setVipChannelEnabled(false);
        consumer.setConsumeFromWhere(ConsumeFromWhere.CONSUME_FROM_FIRST_OFFSET);
        consumer.setAutoCommit(false);
        consumer.setPullBatchSize(4);
        consumer.subscribe(TOPIC, "*");
        try {
            consumer.start();
            var events = consumer.poll(5000);
            for (var event : events) {
                var request = json.readValue(event.getBody(), ReconciliationRequest.class);
                if (!ReconciliationRequest.EVENT_TYPE.equals(event.getTags()) || !request.requestId().equals(event.getKeys())) {
                    throw new IllegalArgumentException("参考目录对账事件编码不符");
                }
                if (store.shouldReconcile(request)) {
                    store.complete(request, search.check(request));
                }
            }
            consumer.commitSync();
            return events.size();
        } finally {
            consumer.shutdown();
        }
    }
}
