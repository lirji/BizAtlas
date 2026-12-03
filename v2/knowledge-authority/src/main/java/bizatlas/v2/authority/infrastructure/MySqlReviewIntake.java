package bizatlas.v2.authority.infrastructure;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;

import bizatlas.v2.authority.application.GovernanceRepository.Administrator;
import bizatlas.v2.authority.application.ReviewIntakeSource;
import bizatlas.v2.authority.application.ReviewIntakeStore;
import bizatlas.v2.authority.application.SubmitReview;
import bizatlas.v2.authority.domain.PublicationErrorCode;
import bizatlas.v2.authority.application.SubmitReview.Rejected;
import bizatlas.v2.authority.domain.ReviewSubmission;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.ObjectMapper;

/** 冻结治理库中的工作稿引用、审核正文和图片许可，保留旧版审核表结构。 */
@Repository
class MySqlReviewIntake implements ReviewIntakeStore {
    private static final String ACTION = "SUBMIT_EDITOR_REVIEW";
    private final ReviewIntakeMapper mapper;
    private final ObjectMapper json;

    MySqlReviewIntake(ReviewIntakeMapper mapper, ObjectMapper json) {
        this.mapper = mapper;
        this.json = json;
    }

    @Override
    public Saved previous(Administrator actor, String command) {
        return mapper.previous(actor, command, ACTION);
    }

    @Override
    public SubmitReview.Receipt save(Administrator actor, ReviewSubmission command, ReviewIntakeSource.Snapshot snapshot) {
        String payload = json.writeValueAsString(snapshot.content());
        String assets = json.writeValueAsString(command.assetIds());
        byte[] sha = command.snapshotDigest(payload, assets);
        Long review = mapper.matching(actor, command.draftId(), sha);
        if (review == null) {
            if (mapper.activeReview(actor, command.draftId())) {
                throw new Rejected(PublicationErrorCode.CONFLICT);
            }
            archive(actor, command, snapshot, payload);
            for (var attachment : snapshot.images()) {
                archiveImage(actor, command.draftId(), attachment);
            }
            requireOne(mapper.insertReview(actor, command, sha, payload, assets));
            review = mapper.matching(actor, command.draftId(), sha);
            if (review == null) {
                throw new Rejected(PublicationErrorCode.UNAVAILABLE);
            }
        }
        requireOne(mapper.audit(actor, command, command.key().toString(), command.requestDigest(), review, ACTION));
        return new SubmitReview.Receipt(review, command.draftId(), command.revision(), HexFormat.of().formatHex(sha));
    }

    private void archive(Administrator actor, ReviewSubmission command, ReviewIntakeSource.Snapshot snapshot, String payload) {
        Long base = snapshot.base() == null ? null : mapper.validBase(actor, snapshot.base(), snapshot.content().type());
        if (base == null && snapshot.base() != null) {
            throw new Rejected(PublicationErrorCode.MISSING);
        }
        Long release = snapshot.base() == null ? null : snapshot.base().release();
        var old = mapper.archive(actor, command.draftId());
        if (old == null) {
            requireOne(mapper.insertArchive(actor, command, base, release, payload));
            return;
        }
        if (!Objects.equals(base, old.versionId()) || !Objects.equals(release, old.baseRelease())
                || old.revision() > command.revision()) {
            throw new Rejected(PublicationErrorCode.CONFLICT);
        }
        if (old.revision() < command.revision()) {
            requireOne(mapper.updateArchive(actor, command, old.revision(), payload));
        } else if (!json.readTree(payload).equals(json.readTree(old.payload()))) {
            throw new Rejected(PublicationErrorCode.CONFLICT);
        }
    }

    private void archiveImage(Administrator actor, String draft, ReviewIntakeSource.Attachment attachment) {
        byte[] digest = imageDigest(attachment);
        var saved = mapper.imageDigest(actor, draft, attachment.metadata().id());
        if (saved == null) {
            requireOne(mapper.insertImage(actor, draft, attachment, digest));
        } else if (!MessageDigest.isEqual(saved.sha(), digest)) {
            throw new Rejected(PublicationErrorCode.CONFLICT);
        }
    }

    private byte[] imageDigest(ReviewIntakeSource.Attachment attachment) {
        try {
            var sha = MessageDigest.getInstance("SHA-256");
            sha.update(json.writeValueAsBytes(attachment.metadata()));
            return sha.digest(attachment.bytes());
        } catch (NoSuchAlgorithmException missing) {
            throw new IllegalStateException("运行环境未提供 SHA-256", missing);
        }
    }

    private static void requireOne(int rows) {
        if (rows != 1) {
            throw new Rejected(PublicationErrorCode.UNAVAILABLE);
        }
    }
}
