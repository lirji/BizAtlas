package bizatlas.v2.assistant;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;

import tools.jackson.core.JacksonException;

import bizatlas.contract.error.ValidationException;

/** 任务执行复用既有精确证据及有向路径读取。无模型入口，也没有写操作注册。 */
public final class AssistantTaskTools {
    private static final Duration TOOL_TIMEOUT = Duration.ofSeconds(5);

    private AssistantTaskTools() {}

    /** 任务仅接受当前助手合同识别的精确知识引用。 */
    public static boolean exactReference(String ref) {
        return ref != null && ConversationGraph.exactReferences(ref).contains(ref);
    }

    /** 只返回已核验结果数量。正文和关系数据保留在权威服务。 */
    public static Result read(Kind tool, long sequence, String first, String second, String bearer)
            throws InterruptedException {
        try (var client = ReferenceAssistant.transport()) {
            return switch (tool) {
                case EXACT -> {
                    var evidence = ReferenceAnswer.evidence(sequence, List.of(first), bearer, client,
                            ReferenceAssistant.localOrigin("BIZATLAS_V2_AUTHORITY_ORIGIN", "http://127.0.0.1:18814"), TOOL_TIMEOUT);
                    yield new Result(evidence.size(), null, null);
                }
                case GRAPH -> {
                    var path = GraphReference.read(client,
                            ReferenceAssistant.localOrigin("BIZATLAS_V2_AI_GRAPH_ORIGIN", "http://127.0.0.1:18818"),
                            Long.toString(sequence), first, second, bearer, TOOL_TIMEOUT).path("paths").path(0);
                    yield new Result(path.path("edges").size(), fingerprint(path.toString()), null);
                }
            };
        } catch (ReferenceAnswer.EvidenceUnavailable failure) {
            return failed(failure.status);
        } catch (GraphReference.EvidenceUnavailable failure) {
            return failed(failure.status);
        } catch (IOException | JacksonException | ValidationException failure) {
            return new Result(0, null, Failure.UNAVAILABLE);
        }
    }

    private static Result failed(int status) {
        return new Result(0, null, switch (status) {
            case 401, 403 -> Failure.FORBIDDEN;
            case 404 -> Failure.MISSING;
            default -> Failure.UNAVAILABLE;
        });
    }

    private static String fingerprint(String exactPath) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(exactPath.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /** 稳定工具名沿用助手只读取证合同。 */
    public enum Kind {
        EXACT(AssistantReadTools.ReadTool.EXACT),
        GRAPH(AssistantReadTools.ReadTool.GRAPH);

        private final String code;

        Kind(AssistantReadTools.ReadTool tool) {
            this.code = tool.definition().getToolDefinition().name();
        }

        public String code() {
            return code;
        }
    }

    /** 适配器仅保留供任务状态机判断的失败类。 */
    public enum Failure { FORBIDDEN, MISSING, UNAVAILABLE }

    /** 对任务持久化层只传递无正文的工具执行回执。 */
    public record Result(int count, String pathFingerprint, Failure failure) {}
}
