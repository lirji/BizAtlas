package bizatlas.publication;

import java.util.*;

import com.fasterxml.jackson.annotation.JsonValue;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import bizatlas.common.ApiError;
import bizatlas.draft.DraftContent;
import bizatlas.identity.PolicyFence;
import bizatlas.knowledge.AtlasRead;
import bizatlas.knowledge.KnowledgeLifecycle;

import static bizatlas.common.ContentDigest.sha256;
import static bizatlas.common.JsonFields.strings;
import static bizatlas.common.RequestIds.requireResourceUuid;
import static bizatlas.common.Rows.number;
import static bizatlas.common.Rows.row;
import static bizatlas.common.Rows.string;
import static bizatlas.knowledge.AtlasRead.*;
import static bizatlas.knowledge.KnowledgeIds.ONLINE_PREFIX;
import static bizatlas.publication.DraftEditor.*;
import static bizatlas.publication.EditorMapper.*;

/** 审阅使用不可变副本。发行只消费已批准的精确快照，并与权限和旧发行保持一致。 */
@Service
class EditorReview {
    private static final String CANDIDATE = "CANDIDATE";
    private enum Status {
        SUBMITTED("SUBMITTED"), APPROVED("APPROVED"), REJECTED("REJECTED"), RELEASED("RELEASED"), WITHDRAWN("WITHDRAWN");
        final String code;
        Status(String code) { this.code = code; }
    }
    enum Action {
        APPROVE("APPROVE"), REJECT("REJECT"), RELEASE("RELEASE"), WITHDRAW("WITHDRAW");
        private final String code;
        Action(String code) { this.code = code; }
        @JsonValue String code() { return code; }
    }

    record Submit(long revision, List<String> images) {}
    record Decision(Action action, String reason) {}
    record Publication(String id, long version, long release) {}
    record Review(long id, String draft, long revision, DraftContent content, List<Image> images, String status, String reason,
                  Publication publication, Base base) {}

    private final ReviewMapper reviews;
    private final EditorMapper drafts;
    private final AtlasRead atlas;
    private final SeedMapper seed;
    private final DraftEditor editor;
    private final PolicyFence fence;
    private final ReleaseSnapshots snapshots;
    private final ObjectMapper json;

    EditorReview(ReviewMapper reviews, EditorMapper drafts, AtlasRead atlas, SeedMapper seed,
                 DraftEditor editor, PolicyFence fence, ReleaseSnapshots snapshots, ObjectMapper json) {
        this.reviews = reviews;
        this.drafts = drafts;
        this.atlas = atlas;
        this.seed = seed;
        this.editor = editor;
        this.fence = fence;
        this.snapshots = snapshots;
        this.json = json;
    }

    List<Review> queue(String login, String workspace) {
        return fence.protect(epoch -> {
            long space = editor.admin(login, workspace).id();
            return reviews.queue(space).stream().map(r -> project(space, r)).toList();
        });
    }

    List<Review> history(String login, String workspace, String draft) {
        return fence.protect(epoch -> {
            var target = editor.target(login, workspace, draft);
            return reviews.drafts(target).stream().map(r -> project(target.space(), r)).toList();
        });
    }

    Review get(String login, String workspace, long id) {
        return fence.protect(epoch -> {
            long space = editor.admin(login, workspace).id();
            return project(space, require(space, id));
        });
    }

    /** 客户端带已预览的插图集合，防止在另一窗口上传的素材悄悄加入送审。 */
    Review submit(String login, String workspace, String draft, Submit command) {
        if (command == null || command.images() == null) throw ApiError.invalid(PublicationErrorCode.REVIEW_SNAPSHOT);
        return fence.change(() -> {
            var target = editor.target(login, workspace, draft);
            var saved = editor.get(target);
            var images = saved.images().stream().map(Image::id).sorted().toList();
            if (saved.revision() != command.revision() || !images.equals(command.images().stream().map(bizatlas.common.RequestIds::requireResourceUuid).sorted().toList())) {
                throw ApiError.draftConflict();
            }
            requireComplete(saved.content());
            String payload = json.writeValueAsString(saved.content());
            String assets = json.writeValueAsString(images);
            byte[] hash = sha256(saved.revision() + "\n" + payload + "\n" + assets);
            Long id = reviews.matching(target, hash);
            if (id == null) {
                if (reviews.drafts(target).stream().anyMatch(r -> Status.SUBMITTED.code.equals(r.status()) || Status.APPROVED.code.equals(r.status()))) {
                    throw ApiError.reviewConflict();
                }
                reviews.submit(target, saved.revision(), hash, payload, assets);
                id = reviews.matching(target, hash);
                drafts.audit(target, "SUBMIT_EDITOR_REVIEW", id.toString());
            }
            return project(target.space(), require(target.space(), id));
        }, ignored -> false);
    }

    /** 重复成功动作返回同一快照。不同动作必须匹配受控的前置状态。 */
    Review decide(String login, String workspace, long id, Decision command) {
        if (command == null || command.action() == null || command.reason() == null
                || command.reason().isBlank() || command.reason().strip().length() > 1000) {
            throw ApiError.invalid(PublicationErrorCode.REVIEW_REASON);
        }
        String reason = command.reason().strip();
        return fence.change(() -> {
            long space = editor.admin(login, workspace).id();
            long actor = editor.accountId(login);
            var review = require(space, id);
            Status requested = switch (command.action()) {
                case APPROVE -> Status.APPROVED;
                case REJECT -> Status.REJECTED;
                case RELEASE -> Status.RELEASED;
                case WITHDRAW -> Status.WITHDRAWN;
            };
            if (requested.code.equals(review.status())) return new Change(project(space, review), false);
            switch (command.action()) {
                // 按自然人要求外部素材独立复核，避免同一人更换账号后批准自己的许可判断。
                case APPROVE -> {
                    if (images(space, review).stream().anyMatch(i -> Reuse.LICENSED.code.equals(i.reuse()))
                            && review.authorPerson().equals(fence.actor(login).personKey())) {
                        throw ApiError.invalid(PublicationErrorCode.REVIEW_INDEPENDENT_LICENSE_REVIEW);
                    }
                    transition(space, review, Status.SUBMITTED, requested, reason);
                }
                case REJECT -> {
                    if (Status.APPROVED.code.equals(review.status())) transition(space, review, Status.APPROVED, requested, reason);
                    else transition(space, review, Status.SUBMITTED, requested, reason);
                }
                case RELEASE -> release(space, actor, login, review, reason);
                case WITHDRAW -> {
                    transition(space, review, Status.RELEASED, requested, reason);
                    if (reviews.withdraw(review.vid()) != 1) throw ApiError.reviewConflict();
                    decision(space, actor, login, review.vid(), KnowledgeLifecycle.WITHDRAWN.code(), reason);
                }
            }
            reviews.auditDecision(space, actor, review.draft(), id, "EDITOR_REVIEW_" + command.action().code(), reason);
            return new Change(project(space, require(space, id)), command.action() == Action.RELEASE || command.action() == Action.WITHDRAW);
        }, Change::visibility).review();
    }

    byte[] previewAsset(String login, String workspace, long id, String asset) {
        return fence.protect(epoch -> {
            long space = editor.admin(login, workspace).id();
            var review = require(space, id);
            if (!strings(json.readTree(review.assetIds())).contains(requireResourceUuid(asset))) throw ApiError.missing();
            Binary image = drafts.image(new Target(space, review.author(), review.draft()), asset);
            if (image == null) throw ApiError.missing();
            return image.bytes();
        });
    }

    private record Change(Review review, boolean visibility) {}

    /**
     * 将批准的冻结稿安装到新的探索清单。调用方持有披露写锁。
     * 在线知识修订沿用原标识并校验当前基准。文件发行的起草来源仍保留，编辑候选使用独立标识。
     */
    private void release(long space, long actor, String login, ReviewMapper.ReviewRow review, String reason) {
        if (!Status.APPROVED.code.equals(review.status())) throw ApiError.reviewConflict();
        var head = atlas.exploreHead(space);
        if (head == null) throw ApiError.missing();
        long headId = head.id();
        long taxonomy = head.taxonomyId();
        var snapshot = project(space, review);
        DraftContent content = snapshot.content();
        Base base = snapshot.base();
        if (base != null && drafts.base(new Target(space, review.author(), review.draft()),
                base.id(), base.version(), base.release(), content.type()) == null) throw ApiError.changed();
        var catalog = atlas.catalogAt(space, headId);
        if (!catalog.path("topics").path(content.topic()).path("domains").has(content.domain())) {
            throw ApiError.invalid(PublicationErrorCode.REVIEW_CLASSIFICATION_CHANGED);
        }
        var stable = base != null && base.id().startsWith(ONLINE_PREFIX) ? base.id() : ONLINE_PREFIX + "n" + review.draft();
        Long item = reviews.editorItem(space, stable);
        long version = 1;
        if (item != null) {
            var current = reviews.currentMember(headId, item);
            // 编辑期间可能已有另一修订发行。过期的在线基准需要重新核对，避免覆盖新的当前成员。
            if (base != null && stable.equals(base.id()) && (current == null || number(current, "version") != base.version())) {
                throw ApiError.changed();
            }
            version = Objects.requireNonNull(reviews.lastVersion(item)) + 1;
        } else {
            var identity = row("workspace_id", space, "stable_id", stable, "type_code", content.type());
            seed.item(identity);
            item = number(identity, "id");
        }

        var body = json.valueToTree(content.fields());
        var wire = row("topic", content.topic(), "domain", content.domain());
        var generation = row("origin", "EDITOR_REVIEW", "review", review.id());
        byte[] digest = sha256(review.payload() + "\n" + review.assetIds());
        var versionRow = row("item_id", item, "version_no", version, "taxonomy_id", taxonomy, "author_account_id", review.author(),
                "title", content.title(), "summary", content.summary(), "scope_text", content.scope(),
                "owner_label", "探索知识维护", "declared_state", CANDIDATE,
                "body", body.toString(), "wire_classification", json.writeValueAsString(wire),
                "generation", json.writeValueAsString(generation), "content_sha", digest);
        seed.card(versionRow);
        long vid = number(versionRow, "id");
        var facets = row("topic", content.topic(), "domain", content.domain());
        for (var term : atlas.taxonomyTerms(taxonomy)) {
            String dimension = string(term, "dimension");
            if (Objects.equals(facets.get(dimension), term.get("code"))) {
                seed.facet(row("version_id", vid, "term_id", number(term, "id"), "is_primary", "domain".equals(dimension)));
            }
        }
        String searchText = content.summary() + " " + String.join(" ", content.fields().values());
        if (content.blocks() != null) searchText += " " + json.writeValueAsString(content.blocks());
        seed.search(row("version_id", vid, "input_sha", digest, "title", content.title(), "search_text", searchText));
        var manifest = snapshots.extend(space, actor, headId, taxonomy, head.sequence(), null, item);
        seed.releaseCard(row("manifest_id", manifest.id(), "item_id", item, "version_id", vid));
        decision(space, actor, login, vid, "EXPLORATION_ALLOWED", reason);
        if (reviews.linkRelease(space, review.id(), vid, manifest.id()) != 1) throw ApiError.reviewConflict();
        snapshots.setHead(space, manifest.id());
    }

    private void decision(long space, long actor, String login, long vid, String code, String reason) {
        seed.decision(row("workspace_id", space, "target_kind", "CARD", "target_pk", vid, "decision", code,
                "actor_id", actor, "actor_person_key", fence.actor(login).personKey(), "reason", reason));
    }

    private void transition(long space, ReviewMapper.ReviewRow review, Status from, Status to, String reason) {
        if (reviews.transition(space, review.id(), from.code, to.code, reason) != 1) throw ApiError.reviewConflict();
    }

    private ReviewMapper.ReviewRow require(long space, long id) {
        var review = reviews.review(space, id);
        if (review == null) throw ApiError.missing();
        return review;
    }

    private Review project(long space, ReviewMapper.ReviewRow review) {
        var draft = drafts.draft(new Target(space, review.author(), review.draft()));
        Base base = draft.baseId() == null ? null : new Base(draft.baseId(), draft.baseVersion(), draft.baseRelease());
        Publication publication = review.vid() == null ? null : new Publication(review.stableId(), review.version(), review.release());
        return new Review(review.id(), review.draft(), review.revision(), json.readValue(review.payload(), DraftContent.class),
                images(space, review).stream().map(Image::from).toList(), review.status(), review.reason(), publication, base);
    }

    private List<ImageRow> images(long space, ReviewMapper.ReviewRow review) {
        var allowed = strings(json.readTree(review.assetIds()));
        return drafts.images(new Target(space, review.author(), review.draft())).stream().filter(i -> allowed.contains(i.id())).toList();
    }
}
