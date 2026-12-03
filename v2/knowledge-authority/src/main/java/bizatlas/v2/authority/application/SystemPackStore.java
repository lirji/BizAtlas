package bizatlas.v2.authority.application;

import java.util.List;
import java.util.Set;

/** 研究包在发行业务快照中批量读取，长正文与证据仅在选集闭合后加载。 */
public interface SystemPackStore {
    Release release(long workspace, long sequence);
    String registeredPack(long workspace, String id, long version);
    String design(Release release);
    List<Card> cards(Release release);
    List<Facet> facets(Release release);
    List<Edge> edges(Release release);
    List<Body> bodies(Release release, Set<Long> versions);
    List<Claim> claims(Set<Long> versions);
    List<Evidence> evidence(long workspace, Set<Long> versions, Set<Long> relations);

    record Release(long workspaceId, long manifestId, long sequence, long researchBase, String taxonomyVersion) {}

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
    record Claim(long versionId, String key, String kind, String text, String level) {}
    record Evidence(Long versionId, Long relationId, String claimKey, String sourceKey, long sourceVersion,
                    String title, String url, String locator, String stance, boolean permitted) {}
}
