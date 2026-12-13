package bizatlas.v2.catalog;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

import bizatlas.contract.error.InfrastructureException;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Expiry;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/**
 * 加速固定发行的模块目录读取。按 Caffeine、Redis、目录 MySQL 投影的顺序查找。
 *
 * <p>版本和模块共同确定目录记录，Redis 另按部署命名空间隔离。Caffeine 合并本实例内
 * 同键的并发冷读。只有已装载发行中的缺失模块可短时留在 L1，给尚未装载的发行保留立即可查的机会。
 *
 * <p>调用入口先验证目录读取权限。这里缓存固定目录的标题、摘要和来源摘要，
 * 知识正文、动态用途和撤回状态由各自的权威读取路径决定。
 */
@Component
class CatalogLookupCache {
    private static final Logger LOGGER = LoggerFactory.getLogger(CatalogLookupCache.class);
    /** 最后一段版本标识绑定 Redis 键及其序列化结构。 */
    private static final String PREFIX = "bizatlas:v2:catalog:reference:v1:";
    private static final String READ_METRIC = "bizatlas.catalog.reads";
    /** 以 Java 字符数限制待解码的 Redis 值，超限回查目录库。 */
    private static final int MAX_SHARED_CHARS = 16_384;

    /** 仅记录在线模块查询的实际下游调用，跳过的阶段不填零，批次预热不计入。 */
    static final String PHASE_METRIC = "bizatlas.catalog.module.duration";
    private final Timer redisGet;
    private final Timer redisSet;
    private final Timer mysqlFind;
    private final CatalogMapper mapper;
    private final StringRedisTemplate redis;
    private final ObjectMapper json;
    private final CatalogCacheSettings settings;
    private final Cache<Lookup, CatalogEntry> local;
    /** 直接命中已有 L1 记录的次数，包含内部空结果。 */
    private final Counter localHits;
    /** 通过发行、模块和必要字段校验的 L2 命中次数。 */
    private final Counter sharedHits;
    /** 实际尝试查询目录库的次数，含缺失结果。 */
    private final Counter databaseReads;
    /** Redis 读取、回填或 JSON 编解码抛出异常的次数。字段不符按未命中处理。 */
    private final Counter sharedErrors;
    private final RedisReadBackoff readBackoff;
    private final Counter sharedBypasses;

    CatalogLookupCache(CatalogMapper mapper, StringRedisTemplate redis, ObjectMapper json,
                       CatalogCacheSettings settings, MeterRegistry meters) {
        this.mapper = mapper;
        this.redis = redis;
        this.json = json;
        this.settings = settings;
        readBackoff = new RedisReadBackoff(settings.redisReadBackoff(), System::nanoTime);
        sharedBypasses = meters.counter("bizatlas.catalog.cache.bypasses", "reason", "read_backoff");
        // 缺失模块使用独立短时限，读命中时沿用条目创建时设置的过期时间。
        local = Caffeine.newBuilder().maximumSize(settings.localEntries())
                .expireAfter(Expiry.creating((Lookup key, CatalogEntry entry) ->
                        entry.moduleKey() == null ? settings.expiryForMissingModule() : settings.localTtl()))
                .build();
        redisGet = meters.timer(PHASE_METRIC, "phase", "redis_get");
        redisSet = meters.timer(PHASE_METRIC, "phase", "redis_set");
        mysqlFind = meters.timer(PHASE_METRIC, "phase", "mysql_find");
        localHits = meters.counter(READ_METRIC, "tier", "l1");
        sharedHits = meters.counter(READ_METRIC, "tier", "l2");
        databaseReads = meters.counter(READ_METRIC, "tier", "mysql");
        sharedErrors = meters.counter("bizatlas.catalog.cache.errors", "tier", "l2");
    }

    /**
     * 在已通过目录权限校验的请求中读取固定发行模块。
     *
     * @param sequence 已请求的发行号
     * @param moduleKey 模块稳定标识
     * @return 目录记录。发行未装载或模块缺失时返回 {@code null}
     */
    CatalogEntry find(int sequence, String moduleKey) {
        var lookup = new Lookup(sequence, moduleKey);
        var existing = local.getIfPresent(lookup);
        if (existing != null) {
            localHits.increment();
            LOGGER.debug("目录读取 L1 命中");
            return existing.moduleKey() == null ? null : existing;
        }
        // Cache.get 合并本实例同键冷读。数据库返回 null 时 Caffeine 不建立条目。
        var loaded = local.get(lookup, this::load);
        return loaded == null || loaded.moduleKey() == null ? null : loaded;
    }

    /** Redis 缺失或数据不符时回源，只有存在的模块才回填共享缓存。 */
    private CatalogEntry load(Lookup lookup) {
        if (!settings.redisEnabled()) {
            return fromDatabase(lookup);
        }
        var attempt = readBackoff.begin();
        if (attempt == null) {
            sharedBypasses.increment();
            return fromDatabase(lookup);
        }
        // 固定快照和部署环境同时参与键空间，避免同名模块或不同环境间复用记录。
        var key = key(lookup);
        try {
            String value = readShared(key, attempt);
            if (value != null && value.length() <= MAX_SHARED_CHARS) {
                var cached = json.readValue(value, CatalogEntry.class);
                // 回填值须自带精确身份。摘要长度与必要字段用于拦截旧格式和不完整值。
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
            // 读 Redis 已失败，本次直接回源，避免再访问同一不可用依赖。
            return fromDatabase(lookup);
        } catch (JacksonException invalid) {
            redisFailure("解析");
        }
        var current = fromDatabase(lookup);
        if (current != null && current.moduleKey() != null) {
            try {
                // 为固定发行集中回填的条目错开过期时点，降低同时回源的压力。
                String encoded = json.writeValueAsString(current);
                redisSet.record(() -> putShared(key, encoded));
            } catch (DataAccessException | JacksonException unavailable) {
                redisFailure("回填");
            }
        }
        return current;
    }

    /** 只计量实际发起的 GET。连接失败或超时从调用结束时退避，异常退出也要释放探测资格。 */
    private String readShared(String key, RedisReadBackoff.Attempt attempt) {
        boolean unavailable = false;
        try {
            return redisGet.record(() -> redis.opsForValue().get(key));
        } catch (QueryTimeoutException | RedisConnectionFailureException failure) {
            // 单键类型错误或请求中断不能据此判定其他键不可用。
            unavailable = true;
            throw failure;
        } finally {
            readBackoff.complete(attempt, !unavailable);
        }
    }

    /** 批次就绪要求回读已配置的共享缓存，普通查询仍允许 Redis 故障回源。 */
    void warmSnapshot(List<CatalogEntry> entries) throws InfrastructureException {
        var keys = entries.stream().map(entry -> key(new Lookup(entry.sequence(), entry.moduleKey()))).toList();
        if (settings.redisEnabled()) {
            var values = entries.stream().map(json::writeValueAsString).toList();
            for (int index = 0; index < keys.size(); index++) {
                putShared(keys.get(index), values.get(index));
            }
            if (!values.equals(redis.opsForValue().multiGet(keys))) {
                throw new InfrastructureException(CacheErrorCode.BATCH_INSTALL_INCOMPLETE);
            }
        }
        for (var entry : entries) {
            local.put(new Lookup(entry.sequence(), entry.moduleKey()), entry);
            if (!entry.equals(find(entry.sequence(), entry.moduleKey()))) {
                throw new InfrastructureException(CacheErrorCode.BATCH_INSTALL_INCOMPLETE);
            }
        }
    }

    private void putShared(String key, String value) {
        long jitter = ThreadLocalRandom.current().nextLong(settings.sharedJitter().toMillis() + 1);
        redis.opsForValue().set(key, value, settings.sharedTtl().plusMillis(jitter));
    }

    /** 删除范围固定在当前撤回发行的具体模块，无须扫描 Redis 或清空其他发行。 */
    void evict(int sequence, List<String> modules) {
        var affected = modules.stream().map(module -> new Lookup(sequence, module)).toList();
        local.invalidateAll(affected);
        if (settings.redisEnabled() && !affected.isEmpty()) {
            redis.delete(affected.stream().map(this::key).toList());
        }
    }

    private String key(Lookup lookup) {
        return PREFIX + settings.namespace() + ":" + lookup.sequence() + ":" + lookup.moduleKey();
    }

    private CatalogEntry fromDatabase(Lookup lookup) {
        databaseReads.increment();
        LOGGER.debug("目录读取 MySQL 回源");
        // LEFT JOIN 用空模块字段保留已装载发行。整个结果为 null 表示发行尚未装载。
        return mysqlFind.record(() -> mapper.find(lookup.sequence(), lookup.moduleKey()));
    }

    private void redisFailure(String operation) {
        sharedErrors.increment();
        LOGGER.debug("目录 Redis {}失败，继续走已授权读取", operation);
    }

    private record Lookup(int sequence, String moduleKey) {}
}
