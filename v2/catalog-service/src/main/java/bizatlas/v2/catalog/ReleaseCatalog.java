package bizatlas.v2.catalog;

import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 以独立事务保存可重建的目录副本，统一校验老版本冲突和幂等重跑。 */
@Service
class ReleaseCatalog {
    private static final Logger LOGGER = LoggerFactory.getLogger(ReleaseCatalog.class);
    private static final String DIGEST_CONFLICT = "已有发行的目录来源摘要发生变化";
    private static final String INCOMPLETE_SNAPSHOT = "已有发行的目录清单不完整";

    private final CatalogMapper mapper;
    private final CatalogLookupCache cache;

    ReleaseCatalog(CatalogMapper mapper, CatalogLookupCache cache) {
        this.mapper = mapper;
        this.cache = cache;
    }

    /** 只读取已装载的精确发行。 */
    Optional<CatalogEntry> find(int sequence, String moduleKey) {
        if (sequence <= 0 || !CatalogSnapshot.isModuleKey(moduleKey)) {
            return Optional.empty();
        }
        return Optional.ofNullable(cache.find(sequence, moduleKey));
    }

    /** 先持同一发行行锁，确保并发安装不会制造部分或重复的子行。 */
    @Transactional
    public void install(CatalogSnapshot snapshot) {
        int sequence = snapshot.sequence();
        mapper.claim(sequence, snapshot.sourceSha256());
        if (!snapshot.sourceSha256().equals(mapper.lockDigest(sequence))) {
            throw new IllegalStateException(DIGEST_CONFLICT);
        }
        int count = mapper.count(sequence);
        if (count == snapshot.modules().size()) {
            LOGGER.info("目录发行 {} 已装载，模块 {}", sequence, count);
            return;
        }
        if (count != 0) {
            throw new IllegalStateException(INCOMPLETE_SNAPSHOT);
        }
        for (var module : snapshot.modules()) {
            mapper.insert(sequence, module);
        }
        LOGGER.info("装载目录发行 {}，模块 {}", sequence, snapshot.modules().size());
    }
}
