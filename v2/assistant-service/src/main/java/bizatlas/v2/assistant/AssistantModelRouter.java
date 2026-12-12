package bizatlas.v2.assistant;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.function.Consumer;
import java.util.function.Supplier;

import bizatlas.contract.error.SystemException;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import tools.jackson.databind.ObjectMapper;

/** Assistant 按任务和当前授权选择一个供应商，失败交回本地用例处理。 */
final class AssistantModelRouter {
    private static final String PREFIX = "BIZATLAS_V2_AI_";
    private static final Set<String> OPENAI_REGIONS = Set.of("global", "us", "eu", "au", "in", "jp");
    private static final int MAX_IN_FLIGHT_PER_PROVIDER = 2;
    private static final String OPENAI_SCOPE = "SCOPE_assistant.model.openai";
    private static final org.slf4j.Logger LOG = LoggerFactory.getLogger(AssistantModelRouter.class);
    private static final AssistantModelRouter DEPLOYED = new AssistantModelRouter(System.getenv(), Clock.systemUTC());

    enum Provider {
        DEEPSEEK("deepseek", "DEEPSEEK_API_KEY", "BIZATLAS_V2_DEEPSEEK_MODEL"),
        OPENAI("openai", "OPENAI_API_KEY", PREFIX + "OPENAI_MODEL");

        final String wireCode;
        final String keyEnv;
        final String modelEnv;

        Provider(String wireCode, String keyEnv, String modelEnv) {
            this.wireCode = wireCode;
            this.keyEnv = keyEnv;
            this.modelEnv = modelEnv;
        }
    }

    enum Selection {
        AUTO("auto", null), DEEPSEEK("deepseek", Provider.DEEPSEEK), OPENAI("openai", Provider.OPENAI);

        final String code;
        final Provider provider;

        Selection(String code, Provider provider) {
            this.code = code;
            this.provider = provider;
        }

        static Selection parse(String code) {
            return Arrays.stream(values()).filter(selection -> selection.code.equals(code)).findFirst()
                    .orElseThrow(IllegalArgumentException::new);
        }
    }

    enum WorkMode {
        QUESTION("question"), PRODUCT_DESIGN("product-design"), SYSTEM_PLANNING("system-planning");

        final String code;

        WorkMode(String code) {
            this.code = code;
        }

        static WorkMode parse(String code) {
            return Arrays.stream(values()).filter(workMode -> workMode.code.equals(code)).findFirst()
                    .orElseThrow(IllegalArgumentException::new);
        }
    }

    enum Task {
        ANSWER("answer", Provider.DEEPSEEK), COMPLEX_ANSWER("complex-answer", Provider.OPENAI),
        PRODUCT_DESIGN("product-design", Provider.OPENAI), SYSTEM_PLANNING("system-planning", Provider.OPENAI),
        TOOL_SELECTION("tool-selection", Provider.OPENAI), PRODUCTION_CANDIDATE("production-candidate", Provider.DEEPSEEK),
        REFERENCE_CLASSIFICATION("reference-classification", Provider.DEEPSEEK),
        GRAPH_EXPLANATION("graph-explanation", Provider.OPENAI);

        final String code;
        final Provider preferred;

        Task(String code, Provider preferred) {
            this.code = code;
            this.preferred = preferred;
        }

        static Task answer(WorkMode mode, boolean graphRequested) {
            return switch (mode) {
                case QUESTION -> graphRequested ? COMPLEX_ANSWER : ANSWER;
                case PRODUCT_DESIGN -> PRODUCT_DESIGN;
                case SYSTEM_PLANNING -> SYSTEM_PLANNING;
            };
        }
    }

    private final Map<String, String> environment;
    private final Clock clock;
    private final URI deepSeekOrigin;
    private final URI openAiFixtureOrigin;
    // 同一部署只登记一个 OpenAI 生成模型，按本地三个有界输出预算复用 SDK 连接。
    private final Map<Integer, ChatModel> openAiClients = new ConcurrentHashMap<>();
    private final Map<Provider, Semaphore> modelSlots = Map.of(
            Provider.OPENAI, new Semaphore(MAX_IN_FLIGHT_PER_PROVIDER),
            Provider.DEEPSEEK, new Semaphore(MAX_IN_FLIGHT_PER_PROVIDER));

    AssistantModelRouter(Map<String, String> environment, Clock clock) {
        this(environment, clock, DeepSeekAssistantModel.ORIGIN, null);
    }

    AssistantModelRouter(Map<String, String> environment, Clock clock, URI deepSeekOrigin, URI openAiOrigin) {
        this.environment = Map.copyOf(environment);
        this.clock = clock;
        this.deepSeekOrigin = deepSeekOrigin;
        this.openAiFixtureOrigin = openAiOrigin;
    }

    static AssistantModelRouter deployed() {
        return DEPLOYED;
    }

    static AssistantModel forCaller(HttpClient transport, ObjectMapper json, Jwt caller, boolean allowedInput, Task task,
                                   Selection selection, boolean streaming, boolean expanded, Consumer<AssistantModel.Usage> usage) {
        return deployed().available(transport, json, caller, allowedInput && AssistantModel.mayUseExternal(caller),
                task, selection, streaming, expanded, usage);
    }

    /** 可用性来自服务端目录和实际授权，不发探测请求，不返回密钥、授权材料或账户模型目录。 */
    Catalog catalog(Jwt caller, ObjectMapper json) {
        boolean allowed = AssistantModel.mayUseExternal(caller);
        var choices = Arrays.stream(Selection.values()).filter(choice -> choice == Selection.AUTO
                || allowed && (configured(choice.provider, caller, Task.ANSWER, json)
                || configured(choice.provider, caller, Task.COMPLEX_ANSWER, json)
                || configured(choice.provider, caller, Task.PRODUCT_DESIGN, json)
                || configured(choice.provider, caller, Task.SYSTEM_PLANNING, json))).map(choice -> choice.code).toList();
        return new Catalog(choices);
    }

    record Catalog(List<String> choices) {}

    /** 供已认证运营角色读取发布配置及实际费用预占，审批原文和通行凭据留在部署环境。 */
    Administration administration(ObjectMapper json) {
        var now = clock.instant();
        var approval = absolutePath(environment.get(PREFIX + "APPROVAL_FILE"));
        var grants = approval == null ? List.<ModelDispatchApproval.Grant>of() : ModelDispatchApproval.read(approval, json, now);
        var providers = Arrays.stream(Provider.values()).map(provider -> {
            String key = environment.get(provider.keyEnv);
            var model = model(provider, key);
            return new Registration(provider.wireCode, model, key != null && !key.isBlank(),
                    grants.stream().filter(grant -> matches(grant, provider, grant.task(), model, key))
                            .map(grant -> grant.task().code).distinct().sorted().toList());
        }).toList();
        var routes = Arrays.stream(Task.values()).map(task -> new Route(task.code, wireCode(provider(task, Selection.AUTO)))).toList();
        List<ModelDispatchApproval.Entry> entries = null;
        try {
            entries = ModelDispatchApproval.snapshot(absolutePath(environment.get(PREFIX + "LEDGER_FILE")));
        } catch (IOException | RuntimeException unavailable) {
            // 账本未配置或暂不可读时费用显示未知。
        }
        var reservations = entries;
        String day = now.atOffset(ZoneOffset.UTC).toLocalDate().toString();
        var budgets = grants.stream().map(grant -> new Budget(grant.provider().wireCode, grant.task().code, grant.expiresAt().toString(),
                grant.maxRequestsPerDay(), grant.maxRequestsTotal(), grant.dayUsd(), grant.totalUsd(),
                reservations == null ? null : ModelDispatchApproval.spend(reservations, grant.id(), day))).toList();
        return new Administration(Boolean.parseBoolean(environment.get(PREFIX + "EXTERNAL_ENABLED")), providers, routes, budgets);
    }

    private static String wireCode(Provider provider) {
        return provider == null ? null : provider.wireCode;
    }

    record Administration(boolean externalEnabled, List<Registration> providers, List<Route> routes, List<Budget> budgets) {}
    record Registration(String provider, String model, boolean credentialConfigured, List<String> approvedTasks) {}
    record Route(String task, String provider) {}
    record Budget(String provider, String task, String expiresAt, int dayRequestLimit, int totalRequestLimit,
                  BigDecimal dayUsdLimit, BigDecimal totalUsdLimit, ModelDispatchApproval.Spend reserved) {}

    /** CLI 的外发仅接受既有 DeepSeek 显式选择。HTTP 请求另外校验 OpenAI 专属作用域。 */
    AssistantModel available(HttpClient transport, ObjectMapper json, Jwt caller, boolean allowed, Task task, Selection selection,
                             boolean streaming, boolean expanded, Consumer<AssistantModel.Usage> usage) {
        return available(transport, json, caller, allowed, task, selection, streaming, expanded, usage, "");
    }

    AssistantModel available(HttpClient transport, ObjectMapper json, Jwt caller, boolean allowed, Task task, Selection selection,
                             boolean streaming, boolean expanded, Consumer<AssistantModel.Usage> usage, String evidenceBinding) {
        Provider provider = provider(task, selection);
        if (!allowed || provider == null || !configured(provider, caller, task, json)) return null;
        String key = environment.get(provider.keyEnv);
        String model = model(provider, key);
        Path policy = absolutePath(environment.get(PREFIX + "APPROVAL_FILE"));
        Path ledger = absolutePath(environment.get(PREFIX + "LEDGER_FILE"));
        int maxTokens = expanded ? SpringAssistantModel.EXPANDED_OUTPUT_TOKENS : SpringAssistantModel.OUTPUT_TOKEN_LIMIT;
        int toolTokens = task == Task.TOOL_SELECTION ? toolOutputTokens(environment.get(PREFIX + "TOOL_MAX_OUTPUT_TOKENS"))
                : SpringAssistantModel.TOOL_OUTPUT_TOKENS;
        if (toolTokens == 0) return null;
        return new AssistantModel() {
            @Override
            public Completion structured(String instructions, String input, Object format) {
                return withModelSlot(provider, () -> dispatch(instructions, input, List.of(), maxTokens)
                        .structured(instructions, input, format));
            }

            @Override
            public List<AssistantMessage.ToolCall> tools(String instructions, String input, List<ToolCallback> definitions) {
                return withModelSlot(provider, () -> dispatch(instructions, input, definitions, toolTokens)
                        .tools(instructions, input, definitions));
            }

            private SpringAssistantModel dispatch(String instructions, String input, List<ToolCallback> tools, int outputTokens) {
                var now = clock.instant();
                String binding = tools.isEmpty() ? evidenceBinding : toolPayloadBinding(evidenceBinding, outputTokens);
                var payload = ModelDispatchApproval.payload(binding, instructions, input, tools);
                var matches = ModelDispatchApproval.read(policy, json, now).stream()
                        .filter(grant -> matches(grant, provider, task, model, key) && grant.payloadSha256().contains(payload.sha256()))
                        .limit(2).toList();
                if (matches.size() != 1 || Thread.currentThread().isInterrupted()) {
                    throw new SystemException(ModelErrorCode.MODEL_DISPATCH_DENIED);
                }
                var grant = matches.getFirst();
                ModelDispatchApproval.reserve(ledger, grant, payload, outputTokens, now);
                LOG.info("助手模型请求已预占额度，供应商 {}，任务 {}", provider.wireCode, task.code);
                var billing = new SpringAssistantModel.Billing(grant.inputUsdPerMillion(), grant.outputUsdPerMillion());
                return switch (provider) {
                    case DEEPSEEK -> DeepSeekAssistantModel.create(transport, json, deepSeekOrigin, key,
                            model, streaming, outputTokens, billing, usage);
                    case OPENAI -> OpenAiAssistantModel.create(openAiClients.computeIfAbsent(outputTokens, tokens ->
                            OpenAiAssistantModel.build(openAiOrigin(), key, model, tokens)), json, model, streaming, outputTokens, billing, usage);
                };
            }
        };
    }

    /** 有效提高工具输出上限要重新批准同一题面与工具定义，默认额度沿用原散列。 */
    static String toolPayloadBinding(String binding, int tokens) {
        return tokens == SpringAssistantModel.TOOL_OUTPUT_TOKENS ? binding : binding + "\nmaxToolOutputTokens=" + tokens;
    }

    /** 单位为供应商输出 Token。无效部署值禁用工具模型，调用方仍可本机取证。 */
    private static int toolOutputTokens(String value) {
        if (value == null) return SpringAssistantModel.TOOL_OUTPUT_TOKENS;
        try {
            int tokens = Integer.parseInt(value);
            return tokens >= SpringAssistantModel.TOOL_OUTPUT_TOKENS && tokens <= SpringAssistantModel.EXPANDED_OUTPUT_TOKENS
                    ? tokens : 0;
        } catch (NumberFormatException invalid) {
            return 0;
        }
    }

    /** 先抢占供应商并发位再读取审批和占额，避免积压请求占用预算或延迟本地回退。 */
    private <T> T withModelSlot(Provider provider, Supplier<T> call) {
        var slots = modelSlots.get(provider);
        if (!slots.tryAcquire()) throw new SystemException(ModelErrorCode.MODEL_CAPACITY_EXHAUSTED);
        try {
            return call.get();
        } finally {
            slots.release();
        }
    }

    Provider provider(Task task, Selection selection) {
        if (selection != Selection.AUTO) return selection.provider;
        String name = environment.get(PREFIX + "ROUTE_" + task.code.replace('-', '_').toUpperCase(Locale.ROOT));
        if (name == null || name.isBlank()) return task.preferred;
        return Arrays.stream(Provider.values()).filter(option -> option.wireCode.equals(name)).findFirst().orElse(null);
    }

    private boolean configured(Provider provider, Jwt caller, Task task, ObjectMapper json) {
        if (provider == Provider.OPENAI && (caller == null || new JwtGrantedAuthoritiesConverter().convert(caller).stream()
                .noneMatch(authority -> authority.getAuthority().equals(OPENAI_SCOPE)))) return false;
        if (!Boolean.parseBoolean(environment.get(PREFIX + "EXTERNAL_ENABLED"))) return false;
        String key = environment.get(provider.keyEnv);
        String model = model(provider, key);
        if (model == null || key == null || key.isBlank() || region(provider) == null) return false;
        Path policy = absolutePath(environment.get(PREFIX + "APPROVAL_FILE"));
        Path ledger = absolutePath(environment.get(PREFIX + "LEDGER_FILE"));
        return policy != null && ledger != null && Files.isRegularFile(ledger, LinkOption.NOFOLLOW_LINKS)
                && ModelDispatchApproval.read(policy, json, clock.instant()).stream()
                .anyMatch(grant -> matches(grant, provider, task, model, key));
    }

    private static Path absolutePath(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            Path path = Path.of(value).normalize();
            return path.isAbsolute() ? path : null;
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    private String model(Provider provider, String key) {
        String model = environment.get(provider.modelEnv);
        return model == null || model.equals(key) || model.startsWith("sk-") || !model.matches("[A-Za-z0-9:_./-]{1,100}") ? null : model;
    }

    private String region(Provider provider) {
        if (provider == Provider.DEEPSEEK) return "cn";
        String selected = environment.getOrDefault(PREFIX + "OPENAI_REGION", "global");
        return OPENAI_REGIONS.contains(selected) ? selected : null;
    }

    private URI openAiOrigin() {
        if (openAiFixtureOrigin != null) return openAiFixtureOrigin;
        String selected = region(Provider.OPENAI);
        return "global".equals(selected) ? OpenAiAssistantModel.ORIGIN
                : URI.create("https://" + selected + ".api.openai.com/v1");
    }

    private boolean matches(ModelDispatchApproval.Grant grant, Provider provider, Task task, String model, String key) {
        return key != null && grant.provider() == provider && grant.task() == task && grant.model().equals(model)
                && grant.region().equals(region(provider))
                && grant.credentialSha256().equals(ModelDispatchApproval.credentialSha256(key));
    }
}
