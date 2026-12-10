package bizatlas.v2.authority.infrastructure;

import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import bizatlas.v2.authority.application.BatchReviewStore.Entry;
import bizatlas.v2.authority.application.BatchReleaseRehearsal.Counts;
import bizatlas.v2.authority.application.GovernanceRepository.Administrator;

/** 所有批次读写绑定已复核的参考空间及操作者。 */
@Mapper
interface BatchReviewMapper {
    Long current(@Param("actor") Administrator actor);

    Entry bySubmission(@Param("actor") Administrator actor, @Param("key") String key);

    Entry byDecision(@Param("actor") Administrator actor, @Param("key") String key);

    Entry byId(@Param("actor") Administrator actor, @Param("id") long id);

    Frozen payload(@Param("actor") Administrator actor, @Param("id") long id);

    int add(@Param("actor") Administrator actor, @Param("key") String key,
            @Param("base") long base, @Param("candidate") long candidate, @Param("sha") byte[] sha,
            @Param("payload") byte[] payload, @Param("generated") ReviewReleaseMapper.GeneratedId generated);

    int decide(@Param("actor") Administrator actor, @Param("id") long id, @Param("key") String key,
               @Param("status") String status, @Param("reason") String reason);

    int copyCards(@Param("from") long previous, @Param("to") long manifest, @Param("replace") List<Long> itemIds);

    boolean regressesCards(@Param("from") long previous, @Param("to") long manifest);

    Counts counts(@Param("manifest") long manifest);

    /** 将二进制列当成单行结果，避免 Mapper 把字节数组解释为多行。 */
    record Frozen(byte[] payload) {}
}
