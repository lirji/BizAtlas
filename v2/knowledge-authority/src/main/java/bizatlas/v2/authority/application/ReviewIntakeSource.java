package bizatlas.v2.authority.application;

import java.util.List;

import bizatlas.draft.DraftContent;
import bizatlas.v2.authority.domain.ReviewSubmission;

/** 审核域通过生产端的公开作者契约冻结送审内容。 */
public interface ReviewIntakeSource {
    /** 凭当前调用者读取已预览的工作修订及精确素材。 */
    Snapshot read(String workspace, ReviewSubmission command, String token);

    record Snapshot(DraftContent content, Base base, List<Attachment> images) {}
    record Base(String id, long version, long release) {}
    record Image(String id, String caption, String alt, String reuse, String sourceUrl, String permissionNote) {}
    record Attachment(Image metadata, byte[] bytes) {}
}
