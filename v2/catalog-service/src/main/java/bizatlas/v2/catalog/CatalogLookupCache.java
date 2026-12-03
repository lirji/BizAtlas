package bizatlas.v2.catalog;

import java.util.concurrent.ThreadLocalRandom;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Expiry;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/** 缓存经授权的不可变目录元数据，权威数据库仍负责首次读取和缓存故障时的读取。 */
@Component
class CatalogLookupCache {
    private static final Logger LOGGER = LoggerFactory.getLogger(CatalogLookupCache.class);
    private static final String PREFIX = "bizatlas:v2:catalog:reference:v1:";
    private static final String READ_METRIC = "bizatlas.catalog.reads";
    private static final int MAX_SHARED_CHARS = 16_384;

    private final CatalogMapper mapper;
    private final StringRedisTemplate redis;
    private final ObjectMapper json;
    private final CatalogCacheSettings settings;
    private final Cache<Lookup, CatalogEntry> local;
    private final Counter localHits;
    private final Counter sharedHits;
    private final Counter databaseReads;
    private final Counter sharedErrors;

    CatalogLookupCache(CatalogMapper mapper, StringRedisTemplate redis, ObjectMapper json,
                       CatalogCacheSettings settings, MeterRegistry meters) {
        this.mapper = mapper;
        this.redis = redis;
        this.json = json;
        this.settings = settings;
        local = Caffeine.newBuilder().maximumSize(settings.localEntries())
                .expireAfter(Expiry.creating((Lookup key, CatalogEntry entry) ->
                        entry.moduleKey() == null ? settings.expiryForMissingModule() : settings.localTtl()))
                .build();
        localHits = meters.counter(READ_METRIC, "tier", "l1");
        sharedHits = meters.counter(READ_METRIC, "tier", "l2");
        databaseReads = meters.counter(READ_METRIC, "tier", "mysql");
        sharedErrors = meters.counter("bizatlas.catalog.cache.errors", "tier", "l2");
    }

    /** 同键冷读合并。只有已提交固定发行中的缺失模块可短时缓存。 */
    CatalogEntry find(int sequence, String moduleKey) {
        var lookup = new Lookup(sequence, moduleKey);
        var existing = local.getIfPresent(lookup);
        if (existing != null) {
            localHits.increment();
            LOGGER.debug("目录读取 L1 命中");
            return existing.moduleKey() == null ? null : existing;
        }
        var loaded = local.get(lookup, this::load);
        return loaded == null || loaded.moduleKey() == null ? null : loaded;
    }

    private CatalogEntry load(Lookup lookup) {
        if (!settings.redisEnabled()) {
            return fromDatabase(lookup);
        }
        var key = PREFIX + settings.namespace() + ":" + lookup.sequence() + ":" + lookup.moduleKey();
        try {
            String value = redis.opsForValue().get(key);
            if (value != null && value.length() <= MAX_SHARED_CHARS) {
                var cached = json.readValue(value, CatalogEntry.class);
                if (cached != null && cached.sequence() == lookup.sequence() && lookup.moduleKey().equals(cached.moduleKey())
                        && cached.sourceSha256() != null && cached.sourceSha256().length() == 64
                        && cached.topic() != null && cached.title() != null && cached.summary() != null) {
                    sharedHits.increment();
                    LOGGER.debug("目录读取 L2 命中");
                    return cached;
                }
            }
        } catch (DataAccessException unavailable) {
            redisFailure("读取");
            return fromDatabase(lookup);
        } catch (JacksonException invalid) {
            redisFailure("解析");
        }
        var current = fromDatabase(lookup);
        if (current != null && current.moduleKey() != null) {
            try {
                long jitter = ThreadLocalRandom.current().nextLong(settings.sharedJitter().toMillis() + 1);
                redis.opsForValue().set(key, json.writeValueAsString(current), settings.sharedTtl().plusMillis(jitter));
            } catch (DataAccessException | JacksonException unavailable) {
                redisFailure("回填");
            }
        }
        return current;
    }

    private CatalogEntry fromDatabase(Lookup lookup) {
        databaseReads.increment();
        LOGGER.debug("目录读取 MySQL 回源");
        return mapper.find(lookup.sequence(), lookup.moduleKey());
    }

    private void redisFailure(String operation) {
        sharedErrors.increment();
        LOGGER.debug("目录 Redis {}失败，继续走已授权读取", operation);
    }

    private record Lookup(int sequence, String moduleKey) {}
}
