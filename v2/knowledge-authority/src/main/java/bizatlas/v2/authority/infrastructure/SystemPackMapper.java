package bizatlas.v2.authority.infrastructure;

import java.util.List;
import java.util.Set;

import bizatlas.v2.authority.application.SystemPackStore;
import bizatlas.v2.authority.domain.ExactKnowledge;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 直接实现只读仓储端口，所有查询和权限数据边界维护在 Mapper XML。 */
@Mapper
interface SystemPackMapper extends SystemPackStore {
    @Override Release release(@Param("workspace") long workspace, @Param("sequence") long sequence);
    @Override Release referenceRelease(@Param("sequence") long sequence);
    @Override Long exportWorkspace(@Param("issuer") byte[] issuer, @Param("subject") byte[] subject, @Param("workspace") String workspace);
    @Override Release privateRelease(@Param("workspace") long workspace, @Param("sequence") long sequence);
    @Override String registeredPack(@Param("workspace") long workspace, @Param("id") String id, @Param("version") long version);
    @Override String frozenPack(@Param("release") Release release, @Param("id") String id, @Param("version") long version);
    @Override String design(@Param("release") Release release);
    @Override List<Card> cards(@Param("release") Release release);
    @Override Long memberVersion(@Param("release") Release release, @Param("exact") ExactKnowledge exact);
    @Override List<Facet> facets(@Param("release") Release release);
    @Override List<Edge> edges(@Param("release") Release release);
    @Override List<Body> bodies(@Param("release") Release release, @Param("versions") Set<Long> versions);
    @Override List<Attachment> attachments(@Param("release") Release release, @Param("versions") Set<Long> versions);
    @Override List<Claim> claims(@Param("versions") Set<Long> versions);
    @Override List<Evidence> evidence(@Param("workspace") long workspace, @Param("versions") Set<Long> versions,
                                      @Param("relations") Set<Long> relations);
}
