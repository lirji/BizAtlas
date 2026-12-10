package bizatlas.v2.contracts;

import bizatlas.contract.error.SystemException;

import bizatlas.contract.error.ValidationException;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;

import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 随各制品打包的版本化消息契约，生产与消费共用同一份 Schema。 */
public enum EventSchema {
    PUBLISHED("KnowledgeVersionPublished.v1", "knowledge-version-published-v1", 4096,
            "version", "originSequence", "policyEpoch"),
    WITHDRAWN("KnowledgeVersionWithdrawn.v1", "knowledge-version-withdrawn-v1", 4096,
            "version", "originSequence", "policyEpoch"),
    BATCH_PREPARED("ExplorationBatchPrepared.v1", "exploration-batch-v1", 1024,
            "batchId", "baseRelease", "candidateRelease", "policyEpoch"),
    BATCH_PUBLISHED("ExplorationBatchPublished.v1", "exploration-batch-v1", 1024,
            "batchId", "baseRelease", "candidateRelease", "policyEpoch"),
    BATCH_WITHDRAWN("ExplorationBatchWithdrawn.v1", "exploration-batch-v1", 1024,
            "batchId", "baseRelease", "candidateRelease", "policyEpoch"),
    RECONCILIATION("ReferenceReconciliationRequested.v1", "reference-reconciliation-requested-v1", 1024,
            "releaseNo", "expectedModules");

    private final String type;
    private final int maxBytes;
    private final List<String> integerFields;
    private final Schema schema;

    EventSchema(String type, String file, int maxBytes, String... integerFields) {
        this.type = type;
        this.maxBytes = maxBytes;
        this.integerFields = List.of(integerFields);
        this.schema = load(file);
    }

    /** 将 Schema 版本与 Broker 标签绑定，避免生产者和消费者独立维护编码。 */
    public String type() {
        return type;
    }

    /** 在投递前和消费解码前核对实际字节，同时拒绝重复键与精度丢失。 */
    public JsonNode read(ObjectMapper json, byte[] payload) {
        if (payload == null || payload.length == 0 || payload.length > maxBytes) {
            throw invalid();
        }
        // 先完成严格解析再做 Schema 校验，防止重复键覆盖已经审定的事件身份字段。
        var node = json.reader().with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
                .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(payload);
        if (node == null || !schema.validate(node).isEmpty()
                || (this == BATCH_PREPARED || this == BATCH_PUBLISHED || this == BATCH_WITHDRAWN)
                        && !type.equals(node.path("type").asString(""))) {
            throw invalid();
        }
        // Schema 的 integer 接受 1.0。保持旧消费者要求的 JSON 整数表示和 long 边界。
        for (String field : integerFields) {
            var value = node.path(field);
            if (!value.isIntegralNumber() || !value.canConvertToLong()) {
                throw invalid();
            }
        }
        return node;
    }

    /** 根据稳定编码选择治理消息版本，未知版本不能进入 Broker。 */
    public static EventSchema governance(String type) {
        if (PUBLISHED.type.equals(type)) {
            return PUBLISHED;
        }
        if (WITHDRAWN.type.equals(type)) {
            return WITHDRAWN;
        }
        if (BATCH_PREPARED.type.equals(type)) return BATCH_PREPARED;
        if (BATCH_PUBLISHED.type.equals(type)) return BATCH_PUBLISHED;
        if (BATCH_WITHDRAWN.type.equals(type)) return BATCH_WITHDRAWN;
        throw new ValidationException(MessageErrorCode.EVENT_VERSION_UNKNOWN);
    }

    private IllegalArgumentException invalid() {
        return new ValidationException(MessageErrorCode.EVENT_SCHEMA_MISMATCH, MessageErrorCode.EVENT_SCHEMA_MISMATCH.format(type));
    }

    private static Schema load(String file) {
        try (var source = EventSchema.class.getResourceAsStream("/event-schemas/" + file + ".schema.json")) {
            if (source == null) {
                throw new SystemException(MessageErrorCode.EVENT_SCHEMA_MISSING, MessageErrorCode.EVENT_SCHEMA_MISSING.format(file), null);
            }
            return SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12).getSchema(source);
        } catch (IOException unavailable) {
            throw new UncheckedIOException("无法读取事件契约 " + file, unavailable);
        }
    }
}
