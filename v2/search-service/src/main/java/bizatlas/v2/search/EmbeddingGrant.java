package bizatlas.v2.search;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.regex.Pattern;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 逐条批准的载荷和持久化额度在派发前校验。查询和装载共享同一份批准与账本。 */
final class EmbeddingGrant {
    private static final int MAX_GRANT_BYTES = 4 * 1024 * 1024;
    private static final int MAX_RESERVATIONS = 50_000;
    private static final int ENTRY_BYTES = Long.BYTES * 2;
    private static final long DAY_MILLIS = Duration.ofDays(1).toMillis();
    private static final long MINUTE_MILLIS = Duration.ofMinutes(1).toMillis();
    private static final Pattern GRANT_ID = Pattern.compile("[a-z0-9][a-z0-9-]{0,63}");
    private static final Pattern SHA256 = Pattern.compile("[a-f0-9]{64}");
    private final Path approval;
    private final Path ledger;
    private final Clock clock;
    private final ObjectMapper json;

    EmbeddingGrant(Path approval, Path ledger, Clock clock, ObjectMapper json) {
        this.approval = approval;
        this.ledger = ledger;
        this.clock = clock;
        this.json = json;
    }

    enum Purpose {
        QUERY("query"), DOCUMENT("document");
        private final String field;
        Purpose(String field) { this.field = field; }
    }

    /** 批量装载绑定父进程刚复核的原始审批和最少历史预占。线上查询沿用独立授权。 */
    record BuildFence(String approvalSha256, int minimumReservations) {
        boolean valid() {
            return SHA256.matcher(approvalSha256).matches()
                    && minimumReservations >= 0 && minimumReservations <= MAX_RESERVATIONS;
        }
    }

    /** 额度以纳美元计，按发送前的 UTF-8 字节上界预占。超时及不完整回执保留预占。 */
    boolean reserve(SemanticEmbeddingProfile profile, String credentialSha256, Purpose purpose, long sequence,
                    String locator, String digest, int tokenUpperBound) {
        return reserve(profile, credentialSha256, purpose, sequence, locator, digest, tokenUpperBound, null);
    }

    boolean reserve(SemanticEmbeddingProfile profile, String credentialSha256, Purpose purpose, long sequence,
                    String locator, String digest, int tokenUpperBound, BuildFence fence) {
        try {
            if (fence != null && !fence.valid()) return false;
            JsonNode grant = readGrant(fence);
            // 带派发凭证的离线查询使用独立额度，拒绝同时包含正文装载的审批。
            if (purpose == Purpose.QUERY && fence != null && grant.has("document")) return false;
            Instant now = clock.instant();
            var context = grant.path(purpose.field).path(Long.toString(sequence));
            var evidence = purpose == Purpose.QUERY ? context : context.path(locator);
            if (!GRANT_ID.matcher(grant.path("grantId").asString("")).matches()
                    || !Instant.parse(grant.path("expiresAt").asString("")).isAfter(now)
                    || Instant.parse(grant.path("notBefore").asString("")).isAfter(now)
                    || !profile.digest().equals(grant.path("profileSha256").asString(""))
                    || !profile.region().equals(grant.path("region").asString(""))
                    || !credentialSha256.equals(grant.path("credentialSha256").asString(""))
                    || !"openai".equals(grant.path("provider").asString(""))
                    || !approved(evidence, purpose, digest)) {
                return false;
            }
            var limits = grant.path("limits");
            long unit = positive(limits, "nanoUsdPerInputToken", 1_000_000L);
            int total = (int) positive(limits, "totalRequests", MAX_RESERVATIONS);
            int day = (int) positive(limits, "dailyRequests", total);
            int minute = (int) positive(limits, "requestsPerMinute", day);
            long totalCost = positive(limits, "totalNanoUsd", 1_000_000_000_000L);
            long dayCost = positive(limits, "dailyNanoUsd", totalCost);
            if (tokenUpperBound > positive(limits, "maxInputTokens", 8192)) return false;
            long charge = Math.multiplyExact(unit, tokenUpperBound);
            if (charge > positive(limits, "maxRequestNanoUsd", dayCost)) return false;
            var account = ledger.resolve(grant.path("grantId").asString() + ".ledger");
            return append(account, now.toEpochMilli(), charge, total, day, minute, totalCost, dayCost,
                    fence == null ? 0 : fence.minimumReservations());
        } catch (IOException | JacksonException | IllegalArgumentException | java.time.DateTimeException
                 | ArithmeticException | OverlappingFileLockException unavailable) {
            // 配置缺失、文件损坏或额度锁繁忙时拒绝外发，词法搜索仍可继续。
            return false;
        }
    }

    private JsonNode readGrant(BuildFence fence) throws IOException {
        if (!Files.isRegularFile(approval, LinkOption.NOFOLLOW_LINKS)
                || !Files.isDirectory(ledger, LinkOption.NOFOLLOW_LINKS)) throw new IOException();
        try (var input = Files.newInputStream(approval, LinkOption.NOFOLLOW_LINKS)) {
            byte[] raw = input.readNBytes(MAX_GRANT_BYTES + 1);
            // 批准的摘要与批准字段必须读取同一份字节，文件被换绑时不能转用新额度。
            if (raw.length > MAX_GRANT_BYTES
                    || fence != null && !fence.approvalSha256().equals(SemanticEmbeddingProfile.sha256(raw))) {
                throw new IOException();
            }
            var grant = json.readTree(raw);
            if (grant == null || !grant.isObject()) throw new IOException();
            return grant;
        }
    }

    private static boolean approved(JsonNode evidence, Purpose purpose, String digest) {
        if (purpose == Purpose.DOCUMENT) return digest.equals(evidence.asString(""));
        for (var item : evidence) if (digest.equals(item.asString(""))) return evidence.isArray();
        return false;
    }

    private static long positive(JsonNode limits, String field, long maximum) throws IOException {
        var value = limits.path(field);
        if (!value.isIntegralNumber() || !value.canConvertToLong() || value.asLong() < 1 || value.asLong() > maximum) {
            throw new IOException();
        }
        return value.asLong();
    }

    private static boolean append(Path account, long now, long charge, int total, int day, int minute,
                                  long totalCost, long dayCost, int minimumReservations) throws IOException {
        try (var journal = FileChannel.open(account, StandardOpenOption.CREATE, StandardOpenOption.READ,
                StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS); var lock = journal.tryLock()) {
            if (lock == null) return false;
            long size = journal.size();
            long count = size / ENTRY_BYTES;
            if (size % ENTRY_BYTES != 0 || count >= total || count < minimumReservations) return false;
            var entries = ByteBuffer.allocate(Math.toIntExact(size));
            while (entries.hasRemaining()) {
                if (journal.read(entries) < 0) throw new IOException();
            }
            entries.flip();
            long spent = 0;
            long spentToday = 0;
            int requestsToday = 0;
            int recent = 0;
            while (entries.hasRemaining()) {
                long started = entries.getLong();
                long reserved = entries.getLong();
                if (started > now || reserved < 1) return false;
                spent = Math.addExact(spent, reserved);
                if (started / DAY_MILLIS == now / DAY_MILLIS) {
                    spentToday = Math.addExact(spentToday, reserved);
                    requestsToday++;
                }
                if (now - started < MINUTE_MILLIS) recent++;
            }
            if (requestsToday >= day || recent >= minute || Math.addExact(spent, charge) > totalCost
                    || Math.addExact(spentToday, charge) > dayCost) return false;
            var entry = ByteBuffer.allocate(ENTRY_BYTES).putLong(now).putLong(charge).flip();
            while (entry.hasRemaining()) journal.write(entry);
            journal.force(true);
            // 首次创建账本也需持久化目录项，避免进程或机器中断使已发请求从总量中消失。
            try (var directory = FileChannel.open(account.getParent(), StandardOpenOption.READ)) {
                directory.force(true);
            }
            return true;
        }
    }
}
