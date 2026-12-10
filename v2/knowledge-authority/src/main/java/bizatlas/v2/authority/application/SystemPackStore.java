package bizatlas.v2.authority.application;

import java.util.List;
import java.util.Set;
import bizatlas.v2.authority.domain.ExactKnowledge;

/** 研究包在发行业务快照中批量读取，长正文与证据仅在选集闭合后加载。 */
public interface SystemPackStore {
    Release release(long workspace, long sequence);
    /** 查询参考探索发行及研究包成员来源，不授予预览或导出权限。 */
    Release referenceRelease(long sequence);
    /** 只有当前有效绑定的个人所有者或团队全空间管理员拥有私域研究包导出权。 */
    Long exportWorkspace(byte[] issuer, byte[] subject, String workspace);
    /** 精确读取导出空间自身的探索发行。私域不依赖参考空间的种子收据。 */
    Release privateRelease(long workspace, long sequence);
    String registeredPack(long workspace, String id, long version);
    /** 原生参考批次和私域组合包只从同一发行实际冻结的集合读取。 */
    String frozenPack(Release release, String id, long version);
    String design(Release release);
    List<Card> cards(Release release);
    /** 读取允许披露的精确成员主键，供原图下载核对当前来源许可。 */
    Long memberVersion(Release release, ExactKnowledge exact);
    List<Facet> facets(Release release);
    List<Edge> edges(Release release);
    List<Body> bodies(Release release, Set<Long> versions);
    /** 批量定位本次选集的冻结附件，预览只披露名称及精确下载标识。 */
    List<Attachment> attachments(Release release, Set<Long> versions);
    List<Claim> claims(Set<Long> versions);
    List<Evidence> evidence(long workspace, Set<Long> versions, Set<Long> relations);

    record Release(long workspaceId, String workspace, long manifestId, long sequence, Long researchBase, String taxonomyVersion) {
        boolean reference() { return ExactKnowledge.WORKSPACE.equals(workspace); }

        /** 保留历史种子收据的精确版本口径，原生清单与私域走同一冻结成员边界。 */
        boolean usesSeedRegistry() { return reference() && researchBase != null; }
    }

    record Card(long versionId, String id, long version, String type, String title, String summary,
                String lifecycle, String primaryDomain, String capabilityLevel) {
        String key() { return id + "@" + version; }
    }

    record Facet(long versionId, String dimension, String code) {}

    /** 必要依赖的已撤回关系保留在内部闭合索引，输出只含当前可读端点。 */
    record Edge(long relationId, String id, long version, String type, String state, String reason,
                long sourceId, long targetId, String strength, String conditions, String inheritPaths,
                String overridePaths, String declaredLevel) {}

    record Body(long versionId, int bodySchema, String scope, String fields, String conditions, boolean authored) {}
    record Attachment(long versionId, String asset, String caption) {}
    record Claim(long versionId, String key, String kind, String text, String level) {}
    record Evidence(Long versionId, Long relationId, String claimKey, String sourceKey, long sourceVersion,
                    String title, String url, String locator, String stance, boolean permitted) {}
}
