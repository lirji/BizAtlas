package bizatlas.v2.catalog;

import static org.junit.jupiter.api.Assertions.*;

import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.List;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisSystemException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import tools.jackson.databind.ObjectMapper;

/** 用确定性替身核对在线路径的计时分母，故障样本也必须保留。 */
class CatalogLookupCacheTest {
    private static final CatalogEntry ENTRY = new CatalogEntry(83, "a".repeat(64), "topic", "module.x", "标题", "摘要");
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private String value;
    private boolean failGet;
    private boolean wrongType;
    private boolean failSet;
    private boolean failDatabase;
    private CatalogEntry row = ENTRY;

    @AfterEach
    void close() {
        meters.close();
    }

    @Test
    void measuresOnlyActualOperationsAcrossColdLocalAndSharedReads() throws Exception {
        var first = cache();
        assertEquals(ENTRY, read(first));
        assertEquals(ENTRY, read(first));
        counts(1, 1, 1);
        assertEquals(ENTRY, read(cache()));
        counts(2, 1, 1);
        cache().warmSnapshot(List.of(ENTRY));
        counts(2, 1, 1);
    }

    @Test
    void failedGetSkipsWriteAndFailedWritePreservesDatabaseResult() {
        failGet = true;
        assertEquals(ENTRY, read(cache()));
        counts(1, 0, 1);
        failGet = false;
        failSet = true;
        assertEquals(ENTRY, read(cache()));
        counts(2, 1, 2);
        assertEquals(2, meters.get("bizatlas.catalog.cache.errors").counter().count());
    }

    @Test
    void missingReleaseAndDatabaseFailureDoNotPopulateEitherCache() {
        var cache = cache();
        row = null;
        assertNull(read(cache));
        failDatabase = true;
        assertThrows(QueryTimeoutException.class, () -> read(cache));
        counts(2, 0, 2);
        failDatabase = false;
        row = ENTRY;
        assertEquals(ENTRY, read(cache));
        counts(3, 1, 3);
    }

    @Test
    void bypassIsLocalAndDoesNotHideDatabaseErrorsOrSkipStrictWarmup() throws Exception {
        var first = cache();
        failGet = true;
        row = null;
        assertNull(read(first));
        failGet = false;
        failDatabase = true;
        assertThrows(QueryTimeoutException.class, () -> read(first));
        failDatabase = false;
        row = ENTRY;
        assertEquals(ENTRY, read(first));
        counts(1, 0, 3);
        assertEquals(2, meters.get("bizatlas.catalog.cache.bypasses").counter().count());
        failSet = true;
        assertThrows(QueryTimeoutException.class, () -> first.warmSnapshot(List.of(ENTRY)));
        failSet = false;
        assertEquals(ENTRY, read(cache()));
        counts(2, 1, 4);
    }

    @Test
    void invalidJsonAndWriteFailureLeaveOtherSharedReadsEnabled() {
        var first = cache();
        value = "{";
        failSet = true;
        assertEquals(ENTRY, read(first));
        value = null;
        row = null;
        assertNull(first.find(84, ENTRY.moduleKey()));
        counts(2, 1, 2);
    }

    @Test
    void wrongTypeOnlyAffectsTheBadKey() {
        var first = cache();
        wrongType = true;
        row = null;
        assertNull(first.find(83, "module.bad"));
        wrongType = false;
        value = new ObjectMapper().writeValueAsString(ENTRY);
        failDatabase = true;
        assertEquals(ENTRY, read(first));
        counts(2, 0, 1);
        assertEquals(0, meters.get("bizatlas.catalog.cache.bypasses").counter().count());
    }

    private CatalogEntry read(CatalogLookupCache cache) {
        return cache.find(ENTRY.sequence(), ENTRY.moduleKey());
    }

    private void counts(long gets, long sets, long queries) {
        var name = CatalogLookupCache.PHASE_METRIC;
        assertEquals(gets, meters.get(name).tag("phase", "redis_get").timer().count());
        assertEquals(sets, meters.get(name).tag("phase", "redis_set").timer().count());
        assertEquals(queries, meters.get(name).tag("phase", "mysql_find").timer().count());
    }

    @SuppressWarnings("unchecked")
    private CatalogLookupCache cache() {
        var mapper = (CatalogMapper) Proxy.newProxyInstance(CatalogMapper.class.getClassLoader(),
                new Class<?>[]{CatalogMapper.class}, (proxy, method, args) -> {
                    if (!method.getName().equals("find")) throw new AssertionError(method);
                    if (failDatabase) throw new QueryTimeoutException("mysql");
                    return row;
                });
        var redis = new StringRedisTemplate() {
            @Override
            public ValueOperations<String, String> opsForValue() {
                return (ValueOperations<String, String>) Proxy.newProxyInstance(ValueOperations.class.getClassLoader(),
                        new Class<?>[]{ValueOperations.class}, (proxy, method, args) -> switch (method.getName()) {
                            case "get" -> {
                                if (wrongType) throw new RedisSystemException("WRONGTYPE", null);
                                if (failGet) throw new QueryTimeoutException("get");
                                yield value;
                            }
                            case "set" -> {
                                if (failSet) throw new QueryTimeoutException("set");
                                value = (String) args[1];
                                yield null;
                            }
                            case "multiGet" -> List.of(value);
                            default -> throw new AssertionError(method);
                        });
            }
        };
        var settings = new CatalogCacheSettings(true, "test", 8, Duration.ofSeconds(45),
                Duration.ofSeconds(2), Duration.ofMinutes(10), Duration.ZERO, Duration.ofSeconds(2));
        return new CatalogLookupCache(mapper, redis, new ObjectMapper(), settings, meters);
    }
}
