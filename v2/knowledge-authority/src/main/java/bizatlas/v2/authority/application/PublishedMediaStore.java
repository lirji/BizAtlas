package bizatlas.v2.authority.application;

import java.util.List;

import bizatlas.v2.authority.domain.ExactKnowledge;

/** 读取由治理拥有的发布快照，无需查询作者正在编辑的草稿或允许跨空间拼接素材。 */
public interface PublishedMediaStore {
    /** 无成员返回 null。当前成员从未通过编辑器发布时，返回不含素材快照的成员。 */
    Snapshot snapshot(String workspace, ExactKnowledge exact, String channel);

    /** 只列出指定快照在所选发行中登记的素材，不读取原图字节。 */
    List<Image> images(String workspace, ExactKnowledge exact, String channel);

    /** 只有素材仍属于精确发行中可见的知识修订时返回经上传校验的原图。 */
    Binary image(String workspace, ExactKnowledge exact, String channel, String asset);

    record Snapshot(long versionId, String payload, Integer assetCount) {}
    record Image(String id, String caption, String alt, String reuse, String sourceUrl, String permissionNote) {}
    record Binary(String id, String caption, String alt, String reuse, String sourceUrl, String permissionNote,
                  byte[] assetSha, byte[] bytes) {}
}
