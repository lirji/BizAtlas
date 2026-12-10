package bizatlas.v2.authority.infrastructure;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;

import bizatlas.draft.DraftContent;
import bizatlas.v2.authority.application.GovernanceRepository.Administrator;
import bizatlas.v2.authority.application.PublishReview;
import bizatlas.v2.authority.domain.PublicationErrorCode;
import bizatlas.v2.authority.application.PublishReview.Rejected;
import bizatlas.v2.authority.application.PublishedReviewStore;
import bizatlas.v2.authority.domain.ExactKnowledge;
import bizatlas.v2.authority.domain.ReviewRelease;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.ObjectMapper;

/** 用 V1 兼容的探索清单格式保存新的独立发行。 */
@Repository
class MySqlPublishedReviews implements PublishedReviewStore {
    private static final String ONLINE_PREFIX = "editor.";
    private static final long FIRST_ONLINE_SEQUENCE = 1_000_000_000L;
    private static final String AUDIT = "EDITOR_REVIEW_RELEASE";
    private static final String DECISION = "EXPLORATION_ALLOWED";
    private static final String EVENT = "KnowledgeVersionPublished.v1";
    private final ReviewReleaseMapper mapper;
    private final GovernanceMapper governance;
    private final ObjectMapper json;

    MySqlPublishedReviews(ReviewReleaseMapper mapper, GovernanceMapper governance, ObjectMapper json) {
        this.mapper = mapper;
        this.governance = governance;
        this.json = json;
    }

    @Override
    public Candidate candidate(Administrator actor, long reviewId) {
        return mapper.candidate(actor, reviewId);
    }

    @Override
    public Head head(Administrator actor) {
        return mapper.head(actor, ExactKnowledge.CHANNEL);
    }

    @Override
    public boolean validBase(Administrator actor, Candidate candidate, String type) {
        return mapper.validBase(actor, candidate, ExactKnowledge.CHANNEL, type);
    }

    @Override
    public PublishReview.Receipt install(Administrator actor, Candidate candidate, Head head, DraftContent content,
                                         ReviewRelease command, long epoch, Function<ExactKnowledge, String> teamCatalog) {
        boolean inheritsIdentity = candidate.baseKnowledgeId() != null && candidate.baseKnowledgeId().startsWith(ONLINE_PREFIX);
        String stable = inheritsIdentity ? candidate.baseKnowledgeId() : ONLINE_PREFIX + "n" + candidate.draftId();
        var item = mapper.item(actor, stable, head.manifestId(), candidate);
        long itemId;
        long versionNo;
        if (item == null) {
            var created = new ReviewReleaseMapper.GeneratedId();
            requireOne(mapper.insertItem(actor, stable, content.type(), created));
            itemId = created.getId();
            versionNo = 1;
        } else {
            boolean sameOrigin = inheritsIdentity ? Objects.equals(item.headVersionId(), candidate.baseVersionId()) : item.sameDraft();
            if (!content.type().equals(item.type()) || item.latestVersion() == null || !sameOrigin) {
                throw new Rejected(PublicationErrorCode.CONFLICT);
            }
            itemId = item.itemId();
            versionNo = Math.incrementExact(item.latestVersion());
        }
        var reference = exact(actor, stable, versionNo);
        long versionId = storeVersion(candidate, head, content, itemId, versionNo);
        String catalog = teamCatalog == null ? null : teamCatalog.apply(reference);
        long manifest = installManifest(actor, head, reference, itemId, versionId, catalog);
        requireOne(mapper.linkReview(actor, candidate.reviewId(), manifest, versionId));
        requireOne(mapper.selectHead(actor, ExactKnowledge.CHANNEL, head.manifestId(), manifest));
        requireOne(governance.addDecision(actor, versionId, DECISION, command.reason()));
        requireOne(governance.advancePolicy());
        String key = command.key().toString();
        byte[] digest = command.requestDigest();
        String eventId = UUID.randomUUID().toString();
        var event = new GovernanceMapper.EventReceipt(eventId, candidate.reviewId(), stable, versionNo, reference.sequence(), epoch);
        requireOne(governance.audit(actor, key, digest, AUDIT, event));
        if (teamCatalog == null) requireOne(governance.outbox(actor, key, digest, EVENT, event));
        return new PublishReview.Receipt(eventId, candidate.reviewId(), stable, versionNo, reference.sequence(), epoch);
    }

    private long storeVersion(Candidate candidate, Head head, DraftContent content, long itemId, long versionNo) {
        var digest = digest(candidate.payload() + "\n" + candidate.assets());
        var version = new ReviewReleaseMapper.VersionRow(itemId, versionNo, head.taxonomyId(), candidate.authorId(), content,
                json.writeValueAsString(content.fields()), json.writeValueAsString(Map.of("topic", content.topic(), "domain", content.domain())),
                json.writeValueAsString(Map.of("origin", "EDITOR_REVIEW", "review", candidate.reviewId())), digest);
        var generated = new ReviewReleaseMapper.GeneratedId();
        requireOne(mapper.insertVersion(version, generated));
        long versionId = generated.getId();
        mapper.facets(versionId, head.taxonomyId(), content);
        String text = content.summary() + " " + String.join(" ", content.fields().values());
        if (content.blocks() != null) {
            text += " " + json.writeValueAsString(content.blocks());
        }
        requireOne(mapper.search(versionId, content.title(), text, digest));
        return versionId;
    }

    private long installManifest(Administrator actor, Head head, ExactKnowledge reference, long itemId, long versionId,
                                 String teamCatalog) {
        var created = new ReviewReleaseMapper.GeneratedId();
        requireOne(mapper.manifest(actor, ExactKnowledge.CHANNEL, head.taxonomyId(), reference.sequence(), created));
        long manifest = created.getId();
        mapper.copyCards(head.manifestId(), manifest, itemId);
        mapper.copyRelations(head.manifestId(), manifest);
        mapper.copyCollections(head.manifestId(), manifest, teamCatalog != null);
        if (teamCatalog != null) {
            var catalog = new ReviewReleaseMapper.GeneratedId();
            requireOne(mapper.reviseCatalog(actor, head.manifestId(), teamCatalog, catalog));
            requireOne(mapper.includeCatalog(manifest, catalog.getId()));
        }
        requireOne(mapper.include(manifest, itemId, versionId));
        return manifest;
    }

    private ExactKnowledge exact(Administrator actor, String stable, long version) {
        try {
            return new ExactKnowledge(mapper.nextOnlineSequence(actor, ExactKnowledge.CHANNEL, FIRST_ONLINE_SEQUENCE), stable, version);
        } catch (IllegalArgumentException invalid) {
            throw new Rejected(PublicationErrorCode.CONFLICT);
        }
    }

    private static byte[] digest(String input) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(input.getBytes(UTF_8));
        } catch (NoSuchAlgorithmException missing) {
            throw new IllegalStateException("运行环境未提供 SHA-256", missing);
        }
    }

    private static void requireOne(int rows) {
        if (rows != 1) {
            throw new Rejected(PublicationErrorCode.CONFLICT);
        }
    }
}
