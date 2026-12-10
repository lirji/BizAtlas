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
                 String region, String accountBudgetRef, Instant expiresAt, Set<String> payloadSha256,
                 int maxRequestsPerDay, int maxRequestsTotal, BigDecimal dayUsd, BigDecimal totalUsd,
                 BigDecimal inputUsdPerMillion, BigDecimal outputUsdPerMillion) {
        boolean validAt(Instant now) {
            return id != null && id.matches("[a-zA-Z0-9_-]{1,64}") && provider != null && task != null
                    && model != null && model.matches("[A-Za-z0-9:_./-]{1,100}")
                    && region != null && !region.isBlank() && accountBudgetRef != null && !accountBudgetRef.isBlank()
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
            var policy = json.readerFor(Policy.class).with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).readValue(bytes);
            if (!(policy instanceof Policy parsed) || parsed.grants() == null) return List.of();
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
            if (lock == null || file.size() > MAX_LEDGER_BYTES) throw new IOException();
            var bytes = ByteBuffer.allocate((int) file.size());
            while (bytes.hasRemaining() && file.read(bytes) >= 0) {
                // 不假设一次文件读取即可取完账本。
            }
            if (bytes.hasRemaining()) throw new IOException();
            var ledgerText = StandardCharsets.US_ASCII.decode(bytes.flip()).toString();
            if (!ledgerText.isEmpty() && !ledgerText.endsWith("\n")) throw new IOException();
            var dayCost = BigDecimal.ZERO;
            var totalCost = BigDecimal.ZERO;
            int dayCalls = 0;
            int totalCalls = 0;
            for (String line : ledgerText.lines().toList()) {
                String[] fields = line.split("\t", -1);
                if (fields.length != 3 || !fields[0].matches("[a-zA-Z0-9_-]{1,64}")
                        || !fields[1].matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")
                        || !fields[2].matches("[0-9]+\\.[0-9]{6}")) throw new IOException();
                if (!fields[0].equals(grant.id())) continue;
                var reserved = new BigDecimal(fields[2]);
                totalCost = totalCost.add(reserved);
                totalCalls++;
                if (fields[1].equals(day)) {
                    dayCost = dayCost.add(reserved);
                    dayCalls++;
                }
            }
            if (dayCalls >= grant.maxRequestsPerDay() || totalCalls >= grant.maxRequestsTotal()
                    || dayCost.add(cost).compareTo(grant.dayUsd()) > 0
                    || totalCost.add(cost).compareTo(grant.totalUsd()) > 0) {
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
}
