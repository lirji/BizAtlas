package bizatlas.v2.contracts;

/** 治理主题和消费组属于交付契约，保持历史隔离命名及 Broker 位点。 */
public final class GovernanceChannel {
    /** 默认主题承接权威发布和撤回。隔离演练使用登记后缀。 */
    public static final String TOPIC = "bizatlas_v2_knowledge_governance";
    /** 正式与预演使用同一稳定命名，由专用网络及 Broker 卷隔离。 */
    public static final String DAILY_NAMESPACE = "daily";
    public static final String DAILY_TOPIC = TOPIC + "_" + DAILY_NAMESPACE;
    public static final String TOPIC_ENV = "BIZATLAS_V2_GOVERNANCE_TOPIC";
    public static final String NAMESERVER_ENV = "BIZATLAS_V2_ROCKETMQ_NAMESERVER";
    /** 出箱发送方的固定组名，修订组名时需检查原 Broker 观测和部署配置。 */
    public static final String PRODUCER = "bizatlas_v2_governance_outbox";
    /** 批次的独立生产组共享同一登记治理主题。 */
    public static final String BATCH_PRODUCER = "bizatlas_v2_exploration_batch_outbox";
    public static final String JOURNAL_ENV = "BIZATLAS_V2_GOVERNANCE_JOURNAL_ENABLED";

    private GovernanceChannel() {}

    /** 批次消费组以服务为单位串行确认三种阶段，旧卡片事件组继续保留原位点。 */
    public static String batchGroup(String component, String topic) {
        var namespace = GovernanceChannel.TOPIC.equals(topic) ? "default" : topic.substring(TOPIC.length() + 1);
        return "bizatlas_v2_batch_" + component + "_" + namespace;
    }

    /**
     * 搜索与图谱各自推进发布和撤回位点。组名保留历史前缀与部署命名空间，
     * 替换制品时可从已有物理位点接续。
     */
    public enum ConsumerGroup {
        SEARCH_PUBLICATION(EventSchema.PUBLISHED, "bizatlas_v2_search_release_"),
        SEARCH_WITHDRAWAL(EventSchema.WITHDRAWN, "bizatlas_v2_search_withdrawal_"),
        GRAPH_PUBLICATION(EventSchema.PUBLISHED, "bizatlas_v2_graph_release_"),
        GRAPH_WITHDRAWAL(EventSchema.WITHDRAWN, "bizatlas_v2_graph_governance_");

        private final EventSchema schema;
        private final String prefix;

        ConsumerGroup(EventSchema schema, String prefix) {
            this.schema = schema;
            this.prefix = prefix;
        }

        public EventSchema schema() { return schema; }
        public String nameFor(String namespace) { return prefix + namespace.replace('-', '_'); }
    }

    /** 当前维护命令只接收回环 Broker 及登记的治理主题。 */
    public static boolean allowed(String nameserver, String topic) {
        return nameserver != null && nameserver.matches("127\\.0\\.0\\.1:[0-9]{1,5}")
                && topic != null && topic.matches(TOPIC + "(_[a-z0-9]{1,20})?");
    }

    public static boolean journalEnabled() {
        return Boolean.parseBoolean(System.getenv(JOURNAL_ENV));
    }
}
