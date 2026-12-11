package bizatlas.v2.authority.application;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.security.NoSuchAlgorithmException;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.UUID;
import java.util.function.BiFunction;

import org.junit.jupiter.api.Test;

import bizatlas.contract.error.BusinessException;
import bizatlas.v2.authority.application.BatchReviewStore.Entry;
import bizatlas.v2.authority.application.GovernanceRepository.Administrator;
import bizatlas.v2.authority.application.ReleaseExplorationBatch.Action;
import bizatlas.v2.authority.application.ReviewExplorationBatch.QualityCheck;
import bizatlas.v2.authority.application.ReviewExplorationBatch.ReviewMode;
import bizatlas.v2.authority.domain.IdentitySubject;
import bizatlas.v2.authority.domain.PublicationErrorCode;
import tools.jackson.databind.ObjectMapper;

/** 验证模式切换、真实人员和显式确认都在依赖准备及发布事务前完成校验。 */
class ExplorationBatchReviewModesTest {
    private static final long BATCH = 1L;
    private static final long BASE = 81L;
    private static final long CANDIDATE = 82L;
    private static final String REASON = "冻结内容及适用范围已经本人核对";
    private static final String REPORT = "本地 AI 协助标出适用范围；本人逐项核对，未发现阻塞。";
    private static final String ISSUER = "http://127.0.0.1/realms/fixture";
    private static final IdentitySubject OWNER = new IdentitySubject(ISSUER, "owner");
    private static final IdentitySubject REVIEWER = new IdentitySubject(ISSUER, "reviewer");
    private static final IdentitySubject OWNER_ALIAS = new IdentitySubject(ISSUER, "owner-alias");
    private static final Administrator OWNER_ROW = new Administrator(1, 10, "owner-person");
    private static final Administrator OWNER_ALIAS_ROW = new Administrator(1, 12, "owner-person");
    private static final Administrator REVIEWER_ROW = new Administrator(1, 11, "separate-person");
    private static final byte[] MANIFEST = """
            {"schemaVersion":1,"baseRelease":81,"candidateRelease":82,"sources":{"src.fixture":{}},
             "taxonomy":null,"catalog":{"topics":{"fixture":{}}},"design":{},
             "cards":[],"relations":[],"packages":[],"media":[]}
            """.getBytes(UTF_8);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final byte[] SHA = BatchManifest.inspect(JSON, MANIFEST).sha();
    private static final String SHA_HEX = HexFormat.of().formatHex(SHA);

    @Test
    void enterpriseRequiresDifferentNaturalPersonAndKeepsExistingCommandShape() {
        var state = new Scenario();
        var enterprise = state.service(ReviewMode.ENTERPRISE);
        rejects(PublicationErrorCode.FORBIDDEN, () -> state.decidePersonal(enterprise, OWNER, state.key, true, quality(REPORT)));
        rejects(PublicationErrorCode.FORBIDDEN,
                () -> enterprise.decide(OWNER_ALIAS, BATCH, state.key, SHA_HEX, "APPROVED", REASON, null, null, null));
        assertEquals("ENTERPRISE", enterprise.decide(REVIEWER, BATCH, state.key, SHA_HEX, "APPROVED", REASON,
                null, null, null).reviewMode());
        assertEquals(1, state.enterpriseWrites);
        assertEquals(0, state.personalWrites);
    }

    @Test
    void personalDecisionRequiresOwnerAdminExplicitAckAndTheSameFrozenSha() {
        var state = new Scenario();
        var personal = state.service(ReviewMode.PERSONAL);
        assertTrue(personal.status(OWNER, BATCH, true, true).mayPersonallyReview());
        assertFalse(personal.status(OWNER, BATCH, false, false).mayPersonallyReview());
        rejects(PublicationErrorCode.INVALID_DECISION,
                () -> state.decidePersonal(personal, OWNER, state.key, false, quality(REPORT)));
        rejects(PublicationErrorCode.CONFLICT, () -> state.decidePersonal(personal, OWNER, state.key, true,
                new QualityCheck("a".repeat(64), REPORT, 0)));
        rejects(PublicationErrorCode.INVALID_DECISION, () -> state.decidePersonal(personal, OWNER, state.key, true,
                new QualityCheck(SHA_HEX, REPORT, 1)));
        rejects(PublicationErrorCode.FORBIDDEN,
                () -> state.decidePersonal(personal, REVIEWER, state.key, true, quality(REPORT)));
        state.ownerIsAdmin = false;
        rejects(PublicationErrorCode.FORBIDDEN,
                () -> state.decidePersonal(personal, OWNER, state.key, true, quality(REPORT)));
        state.ownerIsAdmin = true;
        var receipt = state.decidePersonal(personal, OWNER, state.key, true, quality(REPORT));
        assertEquals(BATCH, receipt.id());
        assertEquals(SHA_HEX, receipt.sha256());
        assertEquals("PERSONAL", receipt.reviewMode());
        assertEquals(0, state.enterpriseWrites);
        assertEquals(1, state.personalWrites);
        assertEquals(receipt, state.decidePersonal(personal, OWNER, state.key, true, quality(REPORT)));
        rejects(PublicationErrorCode.CONFLICT,
                () -> state.decidePersonal(personal, OWNER, state.key, true, quality(REPORT + "改过")));
        assertTrue(personal.status(OWNER, BATCH, true, true).mayPersonallyPublish());
        assertFalse(personal.status(OWNER, BATCH, true, false).mayPersonallyPublish());
    }

    @Test
    void personalPublishReplayIsBoundToConfirmationModeAndCurrentPermission() {
        var state = new Scenario();
        var personal = state.service(ReviewMode.PERSONAL);
        state.decidePersonal(personal, OWNER, state.key, true, quality(REPORT));
        state.previous = new BatchPublicationStore.Recorded(digest(Long.toString(BATCH), SHA_HEX, REASON, "PERSONAL", "true"),
                UUID.randomUUID().toString(), 82L);
        state.currentRelease = CANDIDATE;
        var oldEvent = state.release(personal, Action.PUBLISH, true);
        assertEquals(state.previous.eventId(), oldEvent.eventId());
        rejects(PublicationErrorCode.INVALID_RELEASE, () -> state.release(personal, Action.PUBLISH, null));
        state.ownerIsAdmin = false;
        rejects(PublicationErrorCode.FORBIDDEN, () -> state.release(personal, Action.PUBLISH, true));
        state.ownerIsAdmin = true;
        state.personalConfirmerActive = false;
        rejects(PublicationErrorCode.CONFLICT, () -> state.release(personal, Action.PREPARE, null));
        state.personalConfirmerActive = true;
        var enterprise = state.service(ReviewMode.ENTERPRISE);
        rejects(PublicationErrorCode.FORBIDDEN, () -> state.release(enterprise, Action.PUBLISH, true));
        rejects(PublicationErrorCode.FORBIDDEN, () -> state.release(enterprise, Action.PREPARE, null));
        state.previous = new BatchPublicationStore.Recorded(digest(Long.toString(BATCH), SHA_HEX, REASON),
                UUID.randomUUID().toString(), 83L);
        assertEquals(state.previous.eventId(), state.release(enterprise, Action.WITHDRAW, null).eventId());
    }

    static QualityCheck quality(String report) {
        return new QualityCheck(SHA_HEX, report, 0);
    }

    private static void rejects(PublicationErrorCode code, org.junit.jupiter.api.function.Executable operation) {
        assertEquals(code, assertThrows(BusinessException.class, operation).error());
    }

    private static byte[] digest(String... parts) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(String.join("\n", parts).getBytes(UTF_8));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new AssertionError(unavailable);
        }
    }

    private static <T> T stub(Class<T> type, BiFunction<String, Object[], Object> invocation) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (_proxy, method, args) -> invocation.apply(method.getName(), args)));
    }

    private static final class Scenario {
        private final UUID key = UUID.randomUUID();
        private long currentRelease = BASE;
        private boolean ownerIsAdmin = true;
        private boolean personalConfirmerActive = true;
        private int enterpriseWrites;
        private int personalWrites;
        private Entry row = new Entry(BATCH, BASE, CANDIDATE, SHA, OWNER_ROW.personKey(), "SUBMITTED", null, null, null);
        private BatchPublicationStore.Recorded previous;

        private final GovernanceRepository governance = stub(GovernanceRepository.class, (method, args) -> switch (method) {
            case "lockPolicy" -> 81L;
            case "reviewActor" -> OWNER.equals(args[0]) ? OWNER_ROW : REVIEWER.equals(args[0]) ? REVIEWER_ROW : OWNER_ALIAS_ROW;
            case "administrator" -> ownerIsAdmin && OWNER.equals(args[0]) ? OWNER_ROW : null;
            default -> throw new AssertionError(method);
        });
        private final MembershipRepository policy = stub(MembershipRepository.class, (method, args) -> switch (method) {
            case "snapshotEpoch", "currentEpoch" -> 81L;
            default -> throw new AssertionError(method);
        });
        private final BatchReviewStore store = stub(BatchReviewStore.class, (method, args) -> switch (method) {
            case "byId" -> row;
            case "byDecision" -> "SUBMITTED".equals(row.status()) ? null : row;
            case "current", "highestIssued" -> currentRelease;
            case "payload" -> MANIFEST;
            case "hasActivePersonalConfirmer" -> personalConfirmerActive;
            case "hasActiveReviewer" -> "ENTERPRISE".equals(row.reviewMode());
            case "decide", "decidePersonally" -> {
                boolean personal = "decidePersonally".equals(method);
                if (personal) personalWrites++;
                else enterpriseWrites++;
                row = new Entry(BATCH, BASE, CANDIDATE, SHA, OWNER_ROW.personKey(), (String) args[3], (String) args[4],
                        personal ? "PERSONAL" : "ENTERPRISE", personal ? (String) args[6] : null);
                yield true;
            }
            default -> throw new AssertionError(method);
        });

        private ReviewExplorationBatch service(ReviewMode mode) {
            return new ReviewExplorationBatch(governance, policy, store, JSON, mode, OWNER_ROW.personKey());
        }

        private ReviewExplorationBatch.Receipt decidePersonal(ReviewExplorationBatch service, IdentitySubject actor,
                                                            UUID request, Boolean confirm, QualityCheck check) {
            return service.decide(actor, BATCH, request, SHA_HEX, "APPROVED", REASON, "PERSONAL", confirm, check);
        }

        private bizatlas.v2.contracts.ExplorationBatchEvent release(ReviewExplorationBatch review, Action action,
                                                                   Boolean confirm) {
            var publications = stub(BatchPublicationStore.class, (method, args) -> {
                if ("previous".equals(method)) return previous;
                throw new AssertionError(method);
            });
            var delivery = stub(BatchDeliveryStore.class, (method, args) -> { throw new AssertionError(method); });
            return new ReleaseExplorationBatch(governance, review, publications, delivery)
                    .execute(OWNER, BATCH, key, SHA_HEX, REASON, action, confirm);
        }
    }
}
