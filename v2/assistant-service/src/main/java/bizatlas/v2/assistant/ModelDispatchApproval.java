package bizatlas.v2.assistant;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;

import bizatlas.contract.error.SystemException;
import org.springframework.ai.tool.ToolCallback;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;

/** 供应商授权和费用预占。只读取私有部署配置，账本只记录控制字段和金额。 */
final class ModelDispatchApproval {
    private static final String VERSION = "bizatlas-assistant-egress-v1";
    private static final int MAX_POLICY_BYTES = 256 * 1024;
    private static final int MAX_LEDGER_BYTES = 256 * 1024;
    private static final int MAX_INPUT_BYTES = 32 * 1024;
    // 文本先按 UTF-8 字节保守预占，再给供应商的角色和工具封装留出固定余量。
    private static final int PROTOCOL_TOKEN_RESERVE = 512;
    private static final int MAX_COST_SCALE = 6;

    private ModelDispatchApproval() {}

    /** 配置应由具名批准人生成，单条授权精确绑定供应商、任务、模型和审批后的输入。 */
    record Grant(String id, AssistantModelRouter.Provider provider, AssistantModelRouter.Task task, String model,
                 String region, String accountBudgetRef, String credentialSha256, Instant expiresAt, Set<String> payloadSha256,
                 int maxRequestsPerDay, int maxRequestsTotal, BigDecimal dayUsd, BigDecimal totalUsd,
                 BigDecimal inputUsdPerMillion, BigDecimal outputUsdPerMillion) {
        boolean validAt(Instant now) {
            return id != null && id.matches("[a-zA-Z0-9_-]{1,64}") && provider != null && task != null
                    && model != null && model.matches("[A-Za-z0-9:_./-]{1,100}")
                    && region != null && !region.isBlank() && accountBudgetRef != null && !accountBudgetRef.isBlank()
                    && credentialSha256 != null && credentialSha256.matches("[a-f0-9]{64}")
                    && expiresAt != null && expiresAt.isAfter(now)
                    && payloadSha256 != null && !payloadSha256.isEmpty()
                    && payloadSha256.stream().allMatch(item -> item.matches("[a-f0-9]{64}"))
                    && maxRequestsPerDay > 0 && maxRequestsTotal >= maxRequestsPerDay && maxRequestsTotal <= 1000
                    && amount(dayUsd) && amount(totalUsd) && dayUsd.compareTo(totalUsd) <= 0
                    && amount(inputUsdPerMillion) && amount(outputUsdPerMillion);
        }

        private static boolean amount(BigDecimal value) {
            return value != null && value.signum() > 0 && value.scale() <= MAX_COST_SCALE
                    && value.compareTo(BigDecimal.valueOf(10000)) <= 0;
        }

        BigDecimal cost(int input, int output) {
            return inputUsdPerMillion.multiply(BigDecimal.valueOf(input))
                    .add(outputUsdPerMillion.multiply(BigDecimal.valueOf(output))).movePointLeft(6);
        }
    }

    record Policy(List<Grant> grants) {}

    /** 每次发送重新读取授权文件，使停用和批准到期无须等进程重启。 */
    static List<Grant> read(Path path, ObjectMapper json, Instant now) {
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) return List.of();
        try (var stream = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            byte[] bytes = stream.readNBytes(MAX_POLICY_BYTES + 1);
            if (bytes.length > MAX_POLICY_BYTES) return List.of();
            var tree = json.reader().with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
                    .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(bytes);
            Policy parsed = json.readerFor(Policy.class).with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).readValue(tree);
            if (parsed == null || parsed.grants() == null) return List.of();
            var grants = parsed.grants();
            if (grants.stream().anyMatch(grant -> grant == null || grant.id() == null)
                    || grants.stream().map(Grant::id).distinct().count() != grants.size()) return List.of();
            return grants.stream().filter(grant -> grant.validAt(now)).toList();
        } catch (IOException | RuntimeException invalid) {
            return List.of();
        }
    }

    /** 原始提示词、用户文本、工具名称及参数均纳入批准摘要，不经日志或响应交付。 */
    static Payload payload(String binding, String instructions, String input, List<ToolCallback> tools) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            var fields = new java.util.ArrayList<>(List.of(VERSION, binding, instructions, input));
            for (var tool : tools) {
                var definition = tool.getToolDefinition();
                fields.add(definition.name());
                fields.add(definition.description());
                fields.add(definition.inputSchema());
            }
            int bytes = 0;
            for (String field : fields) {
                byte[] value = field.getBytes(StandardCharsets.UTF_8);
                bytes = Math.addExact(bytes, value.length);
                digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(value.length).array());
                digest.update(value);
            }
            if (bytes > MAX_INPUT_BYTES) throw new SystemException(ModelErrorCode.MODEL_DISPATCH_DENIED);
            return new Payload(HexFormat.of().formatHex(digest.digest()), bytes + PROTOCOL_TOKEN_RESERVE);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /** 私有审批绑定实际注入的高熵凭据。轮换凭据需要重新确认项目和区域。 */
    static String credentialSha256(String key) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    record Payload(String sha256, int inputTokens) {}

    /** 在调用前原子持久化最坏成本；超时或进程退出仍占预算。账本不可用时禁止发出请求。 */
    static synchronized void reserve(Path ledger, Grant grant, Payload payload, int outputTokens, Instant now) {
        if (!grant.validAt(now) || !grant.payloadSha256().contains(payload.sha256())) {
            throw new SystemException(ModelErrorCode.MODEL_DISPATCH_DENIED);
        }
        if (!Files.isRegularFile(ledger, LinkOption.NOFOLLOW_LINKS)) {
            throw new SystemException(ModelErrorCode.MODEL_BUDGET_UNAVAILABLE);
        }
        String day = now.atOffset(ZoneOffset.UTC).toLocalDate().toString();
        BigDecimal cost = grant.cost(payload.inputTokens(), outputTokens).setScale(MAX_COST_SCALE, RoundingMode.CEILING);
        try (var file = FileChannel.open(ledger, StandardOpenOption.READ, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
             var lock = file.tryLock()) {
            if (lock == null) throw new IOException();
            Spend spend = spend(readEntries(file), grant.id(), day);
            if (spend.dayCalls() >= grant.maxRequestsPerDay() || spend.totalCalls() >= grant.maxRequestsTotal()
                    || spend.dayUsd().add(cost).compareTo(grant.dayUsd()) > 0
                    || spend.totalUsd().add(cost).compareTo(grant.totalUsd()) > 0) {
                throw new SystemException(ModelErrorCode.MODEL_BUDGET_EXHAUSTED);
            }
            var record = StandardCharsets.US_ASCII.encode(grant.id() + "\t" + day + "\t" + cost.toPlainString() + "\n");
            if (file.size() + record.remaining() > MAX_LEDGER_BYTES) throw new IOException();
            while (record.hasRemaining()) file.write(record);
            file.force(true);
        } catch (IOException | RuntimeException failure) {
            if (failure instanceof SystemException business) throw business;
            throw new SystemException(ModelErrorCode.MODEL_BUDGET_UNAVAILABLE);
        }
    }

    /** 管理读取沿用相同锁及格式校验，只公开汇总，不披露输入或审批摘要。 */
    static synchronized List<Entry> snapshot(Path ledger) throws IOException {
        if (ledger == null || !Files.isRegularFile(ledger, LinkOption.NOFOLLOW_LINKS)) throw new IOException();
        try (var file = FileChannel.open(ledger, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS);
             var lock = file.tryLock(0, Long.MAX_VALUE, true)) {
            if (lock == null) throw new IOException();
            return readEntries(file);
        }
    }

    private static List<Entry> readEntries(FileChannel file) throws IOException {
        if (file.size() > MAX_LEDGER_BYTES) throw new IOException();
        var bytes = ByteBuffer.allocate((int) file.size());
        while (bytes.hasRemaining() && file.read(bytes) >= 0) {
            // 账本可以分多个底层缓冲区读取。
        }
        if (bytes.hasRemaining()) throw new IOException();
        var text = StandardCharsets.US_ASCII.decode(bytes.flip()).toString();
        if (!text.isEmpty() && !text.endsWith("\n")) throw new IOException();
        var entries = new java.util.ArrayList<Entry>();
        for (String line : text.lines().toList()) {
            String[] fields = line.split("\t", -1);
            if (fields.length != 3 || !fields[0].matches("[a-zA-Z0-9_-]{1,64}")
                    || !fields[1].matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")
                    || !fields[2].matches("[0-9]+\\.[0-9]{6}")) throw new IOException();
            entries.add(new Entry(fields[0], fields[1], new BigDecimal(fields[2])));
        }
        return entries;
    }

    /** 费率账本保留预占，余额计算与管理摘要共用。 */
    static Spend spend(List<Entry> entries, String grantId, String day) {
        var dayCost = BigDecimal.ZERO;
        var totalCost = BigDecimal.ZERO;
        int dayCalls = 0;
        int totalCalls = 0;
        for (var entry : entries) {
            if (!entry.grantId().equals(grantId)) continue;
            totalCost = totalCost.add(entry.usd());
            totalCalls++;
            if (entry.day().equals(day)) {
                dayCost = dayCost.add(entry.usd());
                dayCalls++;
            }
        }
        return new Spend(dayCalls, totalCalls, dayCost, totalCost);
    }

    record Entry(String grantId, String day, BigDecimal usd) {}
    record Spend(int dayCalls, int totalCalls, BigDecimal dayUsd, BigDecimal totalUsd) {}

}
