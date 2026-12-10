package bizatlas.v2.authority.infrastructure;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import bizatlas.contract.error.BusinessException;
import bizatlas.contract.error.SystemException;
import bizatlas.v2.authority.application.BatchDeliveryStore;
import bizatlas.v2.authority.application.BatchProjectionExchange;
import bizatlas.v2.authority.application.MembershipRepository;
import bizatlas.v2.authority.domain.IdentitySubject;
import bizatlas.v2.authority.domain.PublicationErrorCode;
import bizatlas.v2.contracts.EventSchema;
import bizatlas.v2.contracts.ExplorationBatchEvent;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.ObjectWriter;
import tools.jackson.databind.cfg.JsonNodeFeature;

/** 仅权威事务能登记输入及事件，组件确认仅对本组件当前有效的精确事件记账。 */
@Repository
class MySqlBatchDelivery implements BatchDeliveryStore, BatchProjectionExchange {
    private static final int MAX_ARTIFACT_BYTES = 40 * 1024 * 1024;
    private static final List<Component> COMPONENTS = Arrays.stream(Component.values())
            .sorted(java.util.Comparator.comparing(Component::code)).toList();
    private static final HexFormat HEX = HexFormat.of();
    private final BatchDeliveryMapper mapper;
    private final ObjectWriter canonical;
    private final MembershipRepository membership;

    MySqlBatchDelivery(BatchDeliveryMapper mapper, MembershipRepository membership, ObjectMapper json) {
        this.mapper = mapper;
        this.membership = membership;
        this.canonical = json.writer().with(JsonNodeFeature.WRITE_PROPERTIES_SORTED);
    }

    @Override
    public Prepared prepared(long batchId) {
        return mapper.prepared(batchId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void prepare(ExplorationBatchEvent event, Map<String, JsonNode> inputs) {
        var previous = prepared(event.batchId());
        if (previous != null && (event.policyEpoch() <= previous.policyEpoch()
                || !matches(event.batchId(), inputs))) {
            throw rejected(PublicationErrorCode.CONFLICT);
        }
        requireOne(mapper.insertEvent(event, null));
        requireOne(previous == null ? mapper.reserve(event) : mapper.replacePreparation(event, previous.eventId()));
        for (var component : COMPONENTS) {
            var artifact = encode(inputs.get(component.code()));
            requireOne(mapper.insertInput(event.eventId(), component.code(), artifact.rowCount(),
                    artifact.inputSha(), artifact.payload()));
        }
    }

    @Override
    public boolean matches(long batchId, Map<String, JsonNode> inputs) {
        var preparation = prepared(batchId);
        return preparation != null && COMPONENTS.stream().map(component -> {
            var artifact = encode(inputs.get(component.code()));
            return new BatchDeliveryMapper.Proof(component.code(), artifact.rowCount(), HEX.formatHex(artifact.inputSha()));
        }).toList().equals(mapper.proofs(preparation.eventId()));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueue(ExplorationBatchEvent event) {
        var preparation = prepared(event.batchId());
        if (preparation == null) throw rejected(PublicationErrorCode.CONFLICT);
        requireOne(mapper.insertEvent(event, preparation.eventId()));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public ExplorationBatchEvent exhausted(long batchId, String eventId) {
        var exhausted = mapper.lockExhausted(batchId, eventId);
        return exhausted == null ? null : mapper.findEvent(exhausted);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void requeue(ExplorationBatchEvent event) {
        requireOne(mapper.requeue(event.eventId()));
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = 8)
    public List<DeliveryProgress> progress(long batchId) {
        return mapper.progress(batchId).stream().map(row -> new DeliveryProgress(row.type(), row.eventId(),
                row.policyEpoch(), row.brokerConfirmed(), row.attempts(), mapper.confirmedComponents(row.eventId()))).toList();
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED, timeout = 8)
    public Input input(IdentitySubject subject, String eventId, Component component) {
        var event = current(subject, eventId, component);
        var artifact = artifact(eventId, component);
        return new Input(event, artifact.rowCount(), HEX.formatHex(artifact.inputSha()), artifact.payload());
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED, timeout = 8)
    public void confirm(IdentitySubject subject, String eventId, Component component, Confirmation confirmation) {
        var event = current(subject, eventId, component);
        var artifact = artifact(eventId, component);
        if (confirmation == null || !event.equals(confirmation.event()) || confirmation.count() != artifact.rowCount()
                || !HEX.formatHex(artifact.inputSha()).equals(confirmation.sha256())) {
            throw rejected(PublicationErrorCode.CONFLICT);
        }
        // 重复投递可在同一事件及身份下重放，保留第一次真实组件确认的时间。
        mapper.confirm(event, component.client(), component.code(), artifact);
    }

    private ExplorationBatchEvent current(IdentitySubject subject, String eventId, Component component) {
        long epoch = membership.currentEpoch();
        if (!mapper.authorizedWorker(subject, "service-account-" + component.client())) throw rejected(PublicationErrorCode.FORBIDDEN);
        var event = mapper.findEvent(eventId);
        if (event == null) throw rejected(PublicationErrorCode.MISSING);
        // 与替换预装和业务决定串行，避免旧事件在撤回或替换后登记确认。
        var stage = mapper.lockStage(event.batchId());
        String latest = mapper.latestType(event.batchId());
        if (!Objects.equals(latest, event.type())
                || EventSchema.BATCH_PREPARED.type().equals(event.type()) && (!eventId.equals(stage) || event.policyEpoch() != epoch)) {
            throw new Superseded();
        }
        return event;
    }

    private BatchDeliveryMapper.Artifact artifact(String eventId, Component component) {
        var artifact = mapper.artifact(eventId, component.code());
        if (artifact == null) throw rejected(PublicationErrorCode.INCOMPLETE);
        return artifact;
    }

    private BatchDeliveryMapper.Artifact encode(JsonNode input) {
        if (input == null || !input.isArray()) throw rejected(PublicationErrorCode.INCOMPLETE);
        byte[] bytes = canonical.writeValueAsBytes(input);
        if (bytes.length > MAX_ARTIFACT_BYTES) throw rejected(PublicationErrorCode.INCOMPLETE);
        try {
            return new BatchDeliveryMapper.Artifact(input.size(), MessageDigest.getInstance("SHA-256").digest(bytes), bytes);
        } catch (NoSuchAlgorithmException unavailable) {
            throw new SystemException(PublicationErrorCode.UNAVAILABLE, PublicationErrorCode.UNAVAILABLE.message(), unavailable);
        }
    }

    private static void requireOne(int rows) {
        if (rows != 1) throw rejected(PublicationErrorCode.CONFLICT);
    }

    private static BusinessException rejected(PublicationErrorCode code) {
        return new BusinessException(code);
    }
}
