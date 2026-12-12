package bizatlas.v2.assistant;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Supplier;

import bizatlas.contract.error.InfrastructureException;
import bizatlas.contract.error.SystemException;
import bizatlas.contract.error.ValidationException;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonValue;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.function.FunctionToolCallback;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 单轮工具编排只执行允许的读取。各服务复核调用者，多工具结果另核对共同策略修订。 */
final class AssistantReadTools {
    private static final Logger LOG = LoggerFactory.getLogger(AssistantReadTools.class);
    private static final int TOOL_ARGUMENT_LIMIT = 4096;
    private static final int MAX_TOOL_READS = 3;
    private static final int SEARCH_LIMIT = 4;
    static final int HANDOFF_SEARCH_LIMIT = 8;
    private static final int MAX_SUPPLEMENTARY_EVIDENCE = 4;
    private static final int GRAPH_REFERENCE_LENGTH = 203;
    private static final int KNOWLEDGE_ID_LENGTH = 191;
    private static final int FORMULA_LABEL_LENGTH = 128;
    private static final int PROJECT_KEY_LENGTH = 36;
    private static final String PROMPT = "reference-tools-v1";
    static final String MULTIPLE_PROMPT = "reference-multiple-tools-v2";
    private static final String DECLINE_SELECTION = "decline_reference_tools";
    private static final String DECLINE_DESCRIPTION = "问题无可用取证工具或无需取证时结束选择。";
    private static final String MEMBERSHIP_SCOPE = "SCOPE_knowledge.membership.read";
    private static final String FUNCTION_CALL = "function";
    private static final String REFUND_TRIAL = "calculate_coupon_refund_trial";
    private static final String MEMBERSHIP_CHECK = "/api/v2/knowledge/reference/releases/%d/memberships/verify";
    private static final String EMPTY_REFERENCES = "{\"references\":[]}";
    private static final Duration AUTHORITY_TIMEOUT = Duration.ofSeconds(5);
    static final Duration HANDOFF_SEARCH_TIMEOUT = Duration.ofSeconds(2);
    private static final ObjectMapper JSON = new ObjectMapper();

    private AssistantReadTools() {}

    /**
     * 用模型选择本轮只读工具，再按注册参数及原调用者授权执行。无有效选择时返回无证据结果。
     * 规划也只读取指定修订，公式则按已授权的精确版本做确定性计算。
     */
    static Receipt read(long release, String question, Jwt caller, Consumer<AssistantModel.Usage> usage) throws Exception {
        var tools = allowedTools(scopes(caller));
        try (var client = ReferenceAssistant.transport()) {
            var choices = localPlan(question, tools);
            Choice call = choices.isEmpty() ? null : choices.getFirst();
            if (call == null && !explicitInput(question)) {
                var model = selectionModel(release, question, caller, usage, client, AssistantModelRouter.deployed());
                call = singleModelChoice(release, question, tools, model);
            }
            if (call == null) return new Receipt(release, Status.NEEDS_INPUT, null, null);
            String token = caller.getTokenValue();
            var authority = call.tool() == ReadTool.PROJECT ? null : authorityOrigin();
            long before = authority == null ? -1 : policy(release, client, token, authority);
            call.tool().validateArguments(Long.toString(release), call.arguments());
            var data = execute(call.tool(), release, call.arguments(), token, client);
            if (before != -1 && before != policy(release, client, token, authority)) throw new GraphExplanation.SourceChanged();
            return new Receipt(release, Status.EVIDENCE, call.tool().wireName, data);
        }
    }

    /** 一次执行至多三种只读工具。失权、发行变化及输入错误仍中止整个批次。 */
    static ToolBatch readMultiple(long release, String question, Jwt caller, boolean allowPartial,
                                  Consumer<AssistantModel.Usage> usage) throws Exception {
        try (var client = ReferenceAssistant.transport()) {
            return readMultiple(release, question, caller, allowPartial, usage, client, ReadOrigins.deployed(),
                    AssistantModelRouter.deployed());
        }
    }

    static ToolBatch readMultiple(long release, String question, Jwt caller, boolean allowPartial,
                                  Consumer<AssistantModel.Usage> usage, HttpClient client, ReadOrigins origins,
                                  AssistantModelRouter router) throws Exception {
        var granted = scopes(caller);
        if (!granted.contains(MEMBERSHIP_SCOPE)) {
            throw new ValidationException(ModelErrorCode.TOOL_EXECUTION_NOT_ALLOWED);
        }
        var tools = allowedTools(granted);
        String token = caller.getTokenValue();
        var authority = origins.authority().get();
        long before = policy(release, client, token, authority);
        var missing = ReferenceAnswerScope.missingBusinessRecord(question);
        var local = localPlan(question, tools);
        ToolBatch batch;
        var selectionUsage = new AtomicReference<AssistantModel.Usage>();
        var selectionFailure = new AtomicReference<ModelErrorCode>();
        if (missing != null) {
            batch = new ToolBatch(release, Status.NEEDS_INPUT, List.of(), List.of());
        } else if (CouponRefundTrial.requested(question)) {
            batch = refundTrial(release, question, granted, token, client, authority);
        } else if (local.isEmpty() && !explicitInput(question)) {
            var model = selectionModel(release, question, caller, usage.andThen(selectionUsage::set), client, router);
            var natural = selectNaturalTools(question, tools, model, selectionFailure::set);
            // 只在没有模型或其调用失败时执行本机计划。模型明确退出、无效工具和权限变化保持原处置。
            if (ConversationGraph.handoffRequested(question) && (model == null || allowsLocalPlan(selectionFailure.get()))) {
                natural = naturalTools(tools);
            }
            if (!natural.isEmpty() && before != policy(release, client, token, authority)) {
                throw new GraphExplanation.SourceChanged();
            }
            batch = executeNaturalBatch(release, question, natural, allowPartial, token, client, origins);
        } else if (local.isEmpty()) {
            batch = new ToolBatch(release, Status.NEEDS_INPUT, List.of(), List.of());
        } else {
            local.forEach(choice -> choice.tool().validateArguments(Long.toString(release), choice.arguments()));
            batch = executeBatch(release, local, allowPartial,
                    choice -> execute(choice.tool(), release, choice.arguments(), token, client));
        }
        var answer = LocalToolAnswer.from(question, batch, missing);
        if (before != policy(release, client, token, authority)) throw new GraphExplanation.SourceChanged();
        var modelFailure = selectionFailure.get();
        return new ToolBatch(batch.sequence(), batch.status(), batch.results(), batch.omissions(), selectionUsage.get(), answer,
                modelFailure == null ? null : modelFailure.code());
    }

    private static boolean allowsLocalPlan(ModelErrorCode failure) {
        if (failure == null) return false;
        return switch (failure) {
            case MODEL_DISPATCH_DENIED, MODEL_BUDGET_EXHAUSTED, MODEL_BUDGET_UNAVAILABLE, MODEL_CAPACITY_EXHAUSTED,
                    REMOTE_MODEL_UNAVAILABLE, RESPONSE_LIMIT_EXCEEDED -> true;
            default -> false;
        };
    }

    /** 试算工具沿用普通问答的发行和用途复核，保留金额类型及未决条件。 */
    private static ToolBatch refundTrial(long release, String question, List<String> scopes, String token,
                                        HttpClient client, URI authority) throws Exception {
        var receipt = ReferenceAnswer.couponTrial(release, question, token, scopes, stage -> {}, client, authority);
        var trial = receipt.businessTools().refundTrial();
        var status = trial.status() == CouponRefundTrial.Status.CALCULATED ? Status.EVIDENCE : Status.NEEDS_INPUT;
        return new ToolBatch(release, status, List.of(new ToolEvidence(REFUND_TRIAL, trial)), List.of());
    }

    /** 私有项目和计算只使用本轮用户输入。精确证据和关系也不需要供应商重写标识。 */
    static List<Choice> localPlan(String question, List<ReadTool> allowed) {
        var choices = new ArrayList<Choice>(MAX_TOOL_READS);
        var formula = ConversationBusinessTools.formulaInput(question);
        if (formula != null && allowed.contains(ReadTool.FORMULA)) {
            choices.add(new Choice(ReadTool.FORMULA, JSON.valueToTree(formula)));
        }
        var project = ConversationBusinessTools.projectInput(question);
        if (project != null && allowed.contains(ReadTool.PROJECT)) {
            choices.add(new Choice(ReadTool.PROJECT, JSON.valueToTree(project)));
        }
        var references = ConversationGraph.exactReferences(question);
        if (references.size() == 2 && ConversationGraph.requested(question) && allowed.contains(ReadTool.GRAPH)) {
            choices.add(new Choice(ReadTool.GRAPH, JSON.valueToTree(Map.of("root", references.getFirst(), "target", references.getLast()))));
        }
        if (references.size() == 1 && allowed.contains(ReadTool.EXACT)) {
            choices.add(new Choice(ReadTool.EXACT, JSON.valueToTree(Map.of("reference", references.getFirst()))));
        }
        return List.copyOf(choices);
    }

    private static boolean explicitInput(String question) {
        return ConversationBusinessTools.usesLocalInputs(question) || !ConversationGraph.exactReferences(question).isEmpty()
                || CouponRefundTrial.requested(question) || ReferenceAnswerScope.missingBusinessRecord(question) != null;
    }

    private static AssistantModel selectionModel(long release, String question, Jwt caller,
                                                  Consumer<AssistantModel.Usage> usage, HttpClient client,
                                                  AssistantModelRouter router) {
        return router.available(client, JSON, caller, AssistantModel.maySendQuestion(caller, question),
                AssistantModelRouter.Task.TOOL_SELECTION, AssistantModelRouter.Selection.AUTO, false, true, usage, Long.toString(release));
    }

    private static Choice singleModelChoice(long release, String question, List<ReadTool> authorized,
                                            AssistantModel model) throws Exception {
        if (model == null || !authorized.contains(ReadTool.SEARCH)) return null;
        return verifiedChoice(release, requestModelTools(model, PROMPT, question, List.of(ReadTool.SEARCH.definition())),
                List.of(ReadTool.SEARCH));
    }

    /** 供应商选择只读动作；版本、边端点和业务输入始终由原调用者的本地候选决定。 */
    static List<ReadTool> selectNaturalTools(String question, List<ReadTool> authorized, AssistantModel model) throws Exception {
        return selectNaturalTools(question, authorized, model, ignored -> {});
    }

    private static List<ReadTool> selectNaturalTools(String question, List<ReadTool> authorized, AssistantModel model,
                                                     Consumer<ModelErrorCode> failure) throws Exception {
        var allowed = naturalTools(authorized);
        if (model == null || allowed.isEmpty()) return List.of();
        var calls = requestModelTools(model, MULTIPLE_PROMPT, question, naturalDefinitions(authorized), failure);
        if (calls.size() > MAX_TOOL_READS) throw new ValidationException(ModelErrorCode.TOOL_EXECUTION_NOT_ALLOWED);
        var choices = new ArrayList<ReadTool>(calls.size());
        for (var raw : calls) {
            if (DECLINE_SELECTION.equals(raw.name())) {
                if (calls.size() != 1 || !FUNCTION_CALL.equals(raw.type())) {
                    throw new ValidationException(ModelErrorCode.TOOL_EXECUTION_NOT_ALLOWED);
                }
                verifyNoArguments(raw);
                LOG.debug("助手供应商明确结束工具选择");
                return List.of();
            }
            var tool = verifiedTool(raw, allowed);
            if (choices.contains(tool)) throw new ValidationException(ModelErrorCode.TOOL_EXECUTION_NOT_ALLOWED);
            verifyNoArguments(raw);
            choices.add(tool);
        }
        if (!choices.isEmpty()) LOG.debug("助手已校验供应商选择的只读工具 {}", choices.stream().map(tool -> tool.wireName).toList());
        return List.copyOf(choices);
    }

    /** 精确和图谱均依赖本地证据候选，未授权搜索时不生成无锚点计划。 */
    static List<ToolCallback> naturalDefinitions(List<ReadTool> authorized) {
        var tools = naturalTools(authorized);
        if (tools.isEmpty()) return List.of();
        var definitions = new ArrayList<ToolCallback>(tools.size() + 1);
        tools.forEach(tool -> definitions.add(tool.selectionDefinition()));
        definitions.add(ReadTool.definition(DECLINE_SELECTION, DECLINE_DESCRIPTION, Map.of()));
        return List.copyOf(definitions);
    }

    /** 新计划允许明确拒绝，以便供应商使用原生的 required Tool Calling 而无需生成自由文本。 */
    static boolean requiresSelection(List<ToolCallback> definitions) {
        return definitions.stream().anyMatch(tool -> DECLINE_SELECTION.equals(tool.getToolDefinition().name()));
    }

    private static void verifyNoArguments(AssistantMessage.ToolCall raw) {
        try {
            if (arguments(raw).size() != 0) throw new ValidationException(ModelErrorCode.TOOL_ARGUMENTS_INVALID);
        } catch (JacksonException malformed) {
            throw new ValidationException(ModelErrorCode.TOOL_ARGUMENTS_INVALID);
        }
    }

    private static List<ReadTool> naturalTools(List<ReadTool> authorized) {
        if (!authorized.contains(ReadTool.SEARCH)) return List.of();
        return List.of(ReadTool.SEARCH, ReadTool.EXACT, ReadTool.GRAPH).stream().filter(authorized::contains).toList();
    }

    private static List<AssistantMessage.ToolCall> requestModelTools(AssistantModel model, String prompt, String question,
                                                                    List<ToolCallback> tools) throws Exception {
        return requestModelTools(model, prompt, question, tools, ignored -> {});
    }

    private static List<AssistantMessage.ToolCall> requestModelTools(AssistantModel model, String prompt, String question,
                                                                    List<ToolCallback> tools, Consumer<ModelErrorCode> onFailure)
            throws Exception {
        try {
            return model.tools(ReferenceAssistant.prompt(prompt), question, tools);
        } catch (SystemException unavailable) {
            // 只记录稳定故障码，避免将供应商正文、输入或凭据带入本地日志。
            LOG.debug("助手工具选择回退，原因 {}", unavailable.error().code());
            if (unavailable.error() instanceof ModelErrorCode failure) onFailure.accept(failure);
            return List.of();
        }
    }

    /** 整个工具计划复用同一原问句候选。跨系统排程补查继续使用当前调用者、精确发行和纯词法读取。 */
    static ToolBatch executeNaturalBatch(long release, String question, List<ReadTool> plan, boolean allowPartial,
                                         String token, HttpClient client, ReadOrigins origins) throws Exception {
        if (plan.isEmpty()) return new ToolBatch(release, Status.NEEDS_INPUT, List.of(), List.of());
        boolean handoff = ConversationGraph.handoffRequested(question) && plan.contains(ReadTool.EXACT);
        int limit = handoff ? HANDOFF_SEARCH_LIMIT : SEARCH_LIMIT;
        var searchOrigin = origins.search().get();
        var candidates = ReferenceAnswer.search(release, question, token, client, searchOrigin, limit, true);
        var focused = handoff ? HandoffRecall.focused(question, candidates, query -> ReferenceAnswer.search(release, query, token, client,
                searchOrigin, HANDOFF_SEARCH_LIMIT, true, HANDOFF_SEARCH_TIMEOUT)) : List.<String>of();
        var ranked = HandoffRecall.first(focused, candidates, SEARCH_LIMIT);
        if (ranked.isEmpty()) return new ToolBatch(release, Status.NEEDS_INPUT, List.of(), List.of());
        var choices = plan.stream().map(tool -> new Choice(tool, null)).toList();
        var batch = executeBatch(release, choices, allowPartial, choice -> switch (choice.tool()) {
            case SEARCH -> ranked;
            case EXACT -> exactEvidence(release, ranked.getFirst(), token, client, origins.authority().get());
            case GRAPH -> GraphReference.rankedPath(client, origins.graph().get(), release, candidates, token, true, focused);
            default -> throw new ValidationException(ModelErrorCode.TOOL_EXECUTION_NOT_ALLOWED);
        });
        var backup = handoff ? HandoffRecall.first(focused, candidates.stream().skip(SEARCH_LIMIT).toList(), HANDOFF_SEARCH_LIMIT)
                : List.<String>of();
        return completeExactEvidence(batch, ranked.getFirst(), backup, focused, handoff, allowPartial, token, client, origins);
    }

    /** 路径两端和已聚焦的业务操作、规则及回执方式优先，其余预算才补中间步骤。 */
    private static ToolBatch completeExactEvidence(ToolBatch batch, String primary, List<String> additional,
                                                   List<String> focused, boolean handoff, boolean allowPartial, String token,
                                                   HttpClient client, ReadOrigins origins) throws Exception {
        var exact = batch.results().stream().filter(ReadTool.EXACT::returnedIn).findFirst().orElse(null);
        if (exact == null) return batch;
        var graph = batch.results().stream().filter(ReadTool.GRAPH::returnedIn).findFirst().orElse(null);
        var candidates = new ArrayList<String>();
        var nodes = graph == null ? List.<String>of() : ((JsonNode) graph.evidence()).at("/paths/0/nodes").valueStream()
                .map(node -> node.path("ref").asText()).toList();
        if (!nodes.isEmpty()) candidates.addAll(List.of(nodes.getFirst(), nodes.getLast()));
        candidates.addAll(focused.stream().limit(3).toList());
        var intermediate = handoff && nodes.size() > 2 ? nodes.subList(1, nodes.size() - 1) : List.<String>of();
        if (!intermediate.isEmpty()) candidates.add(intermediate.getFirst());
        additional.stream().filter(ref -> !primary.equals(ref) && !nodes.contains(ref)).findFirst().ifPresent(candidates::add);
        candidates.addAll(intermediate);
        candidates.addAll(additional);
        var companions = candidates.stream().filter(ref -> !primary.equals(ref)).distinct()
                .limit(MAX_SUPPLEMENTARY_EVIDENCE).toList();
        if (companions.isEmpty()) return batch;
        try {
            var supplementary = ReferenceAnswer.evidence(batch.sequence(), companions, token, client,
                    origins.authority().get(), AUTHORITY_TIMEOUT);
            var context = (ExactEvidence) exact.evidence();
            var enriched = new ToolEvidence(exact.tool(), new ExactEvidence(context.row(), supplementary, !focused.isEmpty()));
            var results = batch.results().stream().map(result -> result == exact ? enriched : result).toList();
            return new ToolBatch(batch.sequence(), batch.status(), results, batch.omissions());
        } catch (ReferenceAnswer.EvidenceUnavailable failure) {
            return graphEvidenceOmitted(batch, allowPartial, failure.status, failure);
        } catch (InfrastructureException invalidReceipt) {
            // 范围、原文或回执结构不一致时，不能将整批异常折叠成可选依赖暂不可用。
            throw invalidReceipt;
        } catch (IOException failure) {
            return graphEvidenceOmitted(batch, allowPartial, 503, failure);
        }
    }

    private static ToolBatch graphEvidenceOmitted(ToolBatch batch, boolean allowPartial, int status, Exception failure) throws Exception {
        var omitted = omission(new Choice(ReadTool.EXACT, null), allowPartial, status, failure);
        var omissions = new ArrayList<>(batch.omissions());
        omissions.add(omitted);
        return new ToolBatch(batch.sequence(), Status.PARTIAL_EVIDENCE, batch.results(), List.copyOf(omissions));
    }

    /** 对可恢复失败只返回稳定编码，故障服务的错误内容和请求参数留在该服务内。 */
    static ToolBatch executeBatch(long release, List<Choice> choices, boolean allowPartial, ToolReader reader) throws Exception {
        var evidence = new ArrayList<ToolEvidence>(choices.size());
        var omissions = new ArrayList<ToolOmission>();
        Exception failed = null;
        for (var choice : choices) {
            try {
                evidence.add(new ToolEvidence(choice.tool().wireName, reader.read(choice)));
            } catch (ReferenceAnswer.EvidenceUnavailable failure) {
                omissions.add(omission(choice, allowPartial, failure.status, failure));
                failed = failure;
            } catch (GraphReference.EvidenceUnavailable failure) {
                omissions.add(omission(choice, allowPartial, failure.status, failure));
                failed = failure;
            } catch (ReferenceFormula.FormulaUnavailable failure) {
                omissions.add(omission(choice, allowPartial, failure.status, failure));
                failed = failure;
            } catch (IOException failure) {
                omissions.add(omission(choice, allowPartial, 503, failure));
                failed = failure;
            }
        }
        if (evidence.isEmpty() && failed != null) throw failed;
        var status = omissions.isEmpty() ? Status.EVIDENCE : Status.PARTIAL_EVIDENCE;
        return new ToolBatch(release, status, List.copyOf(evidence), List.copyOf(omissions));
    }

    private static ToolOmission omission(Choice choice, boolean allowPartial, int status, Exception failure) throws Exception {
        if (allowPartial && status == 404) return new ToolOmission(choice.tool().wireName, Omission.MISSING);
        if (allowPartial && status >= 500) return new ToolOmission(choice.tool().wireName, Omission.UNAVAILABLE);
        throw failure;
    }

    @FunctionalInterface
    interface ToolReader {
        Object read(Choice choice) throws Exception;
    }

    static List<String> scopes(Jwt caller) {
        return new JwtGrantedAuthoritiesConverter().convert(caller).stream().map(GrantedAuthority::getAuthority).toList();
    }

    private static List<ReadTool> allowedTools(List<String> scopes) {
        var tools = Arrays.stream(ReadTool.values()).filter(tool -> tool.authorized(scopes)).toList();
        if (tools.isEmpty()) throw new ValidationException(ModelErrorCode.TOOL_EXECUTION_NOT_ALLOWED);
        return tools;
    }

    /** 启动任何工具前验证整个选择，重复工具也计为越过调用预算。 */
    static List<Choice> verifiedChoices(long release, List<AssistantMessage.ToolCall> calls, List<ReadTool> tools) {
        if (calls.size() > MAX_TOOL_READS) throw new ValidationException(ModelErrorCode.TOOL_EXECUTION_NOT_ALLOWED);
        var used = EnumSet.noneOf(ReadTool.class);
        var choices = new ArrayList<Choice>(calls.size());
        for (var call : calls) {
            var choice = verifiedChoice(release, List.of(call), tools);
            if (!used.add(choice.tool())) throw new ValidationException(ModelErrorCode.TOOL_EXECUTION_NOT_ALLOWED);
            choices.add(choice);
        }
        return List.copyOf(choices);
    }

    /** 精确发行的策略修订随撤回及应用授权变化推进，任一变化均丢弃聚合证据。 */
    static long policy(long release, HttpClient client, String token, URI authority) throws IOException, InterruptedException {
        return policy(release, client, token, authority, AUTHORITY_TIMEOUT);
    }

    /** 本机补证回退只使用本轮剩余时间确认当前策略。 */
    static long policy(long release, HttpClient client, String token, URI authority, Duration timeout)
            throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(authority.resolve(MEMBERSHIP_CHECK.formatted(release)))
                .timeout(timeout).header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(EMPTY_REFERENCES)).build();
        var response = AssistantHttpBody.read(client, request, 2048);
        if (response.statusCode() != 200) throw new ReferenceAnswer.EvidenceUnavailable(response.statusCode());
        var receipt = JSON.readTree(response.body());
        var sequence = receipt.path("sequence");
        var epoch = receipt.path("policyEpoch");
        if (!sequence.isIntegralNumber() || !sequence.canConvertToLong() || sequence.asLong() != release
                || !epoch.isIntegralNumber() || !epoch.canConvertToLong() || epoch.asLong() < 1
                || !receipt.path("members").isArray() || !receipt.path("members").isEmpty()) {
            throw new ReferenceAnswer.EvidenceUnavailable(503);
        }
        return epoch.asLong();
    }

    /** 模型不能越过允许列表、调用次数和严格参数格式。 */
    static Choice verifiedChoice(long release, List<AssistantMessage.ToolCall> calls, List<ReadTool> tools) {
        if (calls.isEmpty()) {
            return null;
        }
        if (calls.size() != 1) {
            throw new ValidationException(ModelErrorCode.TOOL_EXECUTION_NOT_ALLOWED);
        }
        var raw = calls.getFirst();
        var tool = verifiedTool(raw, tools);
        var args = arguments(raw);
        if (args.size() != tool.properties.size() || !args.propertyNames().containsAll(tool.properties.keySet())) {
            throw new ValidationException(ModelErrorCode.TOOL_ARGUMENTS_INVALID);
        }
        tool.validateArguments(Long.toString(release), args);
        return new Choice(tool, args);
    }

    private static ReadTool verifiedTool(AssistantMessage.ToolCall raw, List<ReadTool> allowed) {
        if (!FUNCTION_CALL.equals(raw.type())) throw new ValidationException(ModelErrorCode.TOOL_EXECUTION_NOT_ALLOWED);
        return allowed.stream().filter(item -> item.wireName.equals(raw.name())).findFirst()
                .orElseThrow(() -> new ValidationException(ModelErrorCode.TOOL_EXECUTION_NOT_ALLOWED));
    }

    private static JsonNode arguments(AssistantMessage.ToolCall raw) {
        if (raw.arguments() == null || raw.arguments().length() > TOOL_ARGUMENT_LIMIT) {
            throw new ValidationException(ModelErrorCode.TOOL_ARGUMENTS_INVALID);
        }
        var args = JSON.reader().with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
                .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(raw.arguments());
        if (args == null || !args.isObject()) throw new ValidationException(ModelErrorCode.TOOL_ARGUMENTS_INVALID);
        return args;
    }

    private static Object execute(ReadTool tool, long release, JsonNode args, String token, HttpClient client) throws Exception {
        String sequence = Long.toString(release);
        return switch (tool) {
            case SEARCH -> ReferenceAnswer.search(release, text(args, "query", ReferenceAnswer.MAX_QUERY_LENGTH),
                    token, client, ReferenceAssistant.localOrigin("BIZATLAS_V2_SEARCH_ORIGIN", "http://127.0.0.1:18813"), SEARCH_LIMIT, true);
            case EXACT -> exactEvidence(release, text(args, "reference", GRAPH_REFERENCE_LENGTH), token, client,
                    authorityOrigin());
            case GRAPH -> GraphReference.path(sequence, text(args, "root", GRAPH_REFERENCE_LENGTH), text(args, "target", GRAPH_REFERENCE_LENGTH), token);
            case FORMULA -> ReferenceFormula.compute(sequence, text(args, "knowledgeId", KNOWLEDGE_ID_LENGTH),
                    Long.toString(number(args, "version")), text(args, "label", FORMULA_LABEL_LENGTH), args.path("facts"), token);
            case PROJECT -> project(release, text(args, "key", PROJECT_KEY_LENGTH), number(args, "revision"), token, client, true);
        };
    }

    private static ExactEvidence exactEvidence(long release, String reference, String token, HttpClient client,
                                               URI authority) throws IOException, InterruptedException {
        var row = ReferenceAnswer.evidence(release, List.of(reference), token, client, authority, AUTHORITY_TIMEOUT).getFirst();
        return new ExactEvidence(row);
    }

    /** 同一读取用于对话和独立工具，规划服务按原调用者重新授权。 */
    static JsonNode project(long release, String key, long revision, String token, HttpClient client)
            throws IOException, InterruptedException {
        return project(release, key, revision, token, client, false);
    }

    private static JsonNode project(long release, String key, long revision, String token, HttpClient client, boolean referenceWorkspace)
            throws IOException, InterruptedException {
        validateProject(key, revision);
        // 独立参考工具只组合此参考空间，个人会话继续按规划服务解析其默认项目空间。
        var target = ReferenceAssistant.localOrigin("BIZATLAS_V2_PLANNING_ORIGIN", "http://127.0.0.1:18822")
                .resolve("/api/v2/planning/projects/" + key + "/revisions/" + revision + (referenceWorkspace ? "?workspace=reference" : ""));
        var request = HttpRequest.newBuilder(target).timeout(Duration.ofSeconds(7)).header("Authorization", "Bearer " + token).GET().build();
        var response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        try (var body = response.body()) {
            if (response.statusCode() != 200) {
                throw new ReferenceAnswer.EvidenceUnavailable(response.statusCode());
            }
            var result = JSON.readTree(ReferenceAssistant.boundedUtf8(body, 64 * 1024));
            if (!key.equals(result.path("key").asText()) || result.path("revision").asLong() != revision
                    || result.path("release").asLong() != release || !result.path("context").isObject()) {
                throw new ReferenceAnswer.EvidenceUnavailable(404);
            }
            return result;
        }
    }

    private static void validateProject(String key, long revision) {
        if (!key.matches("[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}") || revision < 1 || revision > Integer.MAX_VALUE) {
            throw new ValidationException(ModelErrorCode.TOOL_ARGUMENTS_INVALID);
        }
    }

    private static String text(JsonNode args, String key, int max) {
        var field = args.path(key);
        String value = field.asString("");
        if (!field.isTextual() || value.isBlank() || value.length() > max) {
            throw new ValidationException(ModelErrorCode.TOOL_ARGUMENTS_INVALID);
        }
        return value;
    }

    private static long number(JsonNode args, String key) {
        var field = args.path(key);
        if (!field.isIntegralNumber() || !field.canConvertToLong() || field.asLong() < 1) {
            throw new ValidationException(ModelErrorCode.TOOL_ARGUMENTS_INVALID);
        }
        return field.asLong();
    }

    enum ReadTool {
        SEARCH("search_reference_knowledge", "按业务问题搜索当前发行的知识。", Set.of("knowledge.search.read", "knowledge.membership.read"),
                Map.of("query", "string")),
        EXACT("read_reference_version", "读取本轮提供的精确知识版本作为助手证据。",
                Set.of("knowledge.membership.read", "knowledge.assistant.context"), Map.of("reference", "string")),
        GRAPH("read_reference_path", "读取两个已给出 id@version 的精确知识关系路径。", Set.of("knowledge.membership.read"),
                Map.of("root", "string", "target", "string")),
        FORMULA("calculate_reference_formula", "对已给出的知识、公式和数值执行确定性计算。", Set.of("assistant.calculate", "knowledge.membership.read"),
                Map.of("knowledgeId", "string", "version", "integer", "label", "string", "facts", "object")),
        PROJECT("read_project_revision", "读取调用者本人项目的已知 UUID 和历史修订号。", Set.of("planning.read"),
                Map.of("key", "string", "revision", "integer"));

        private final String wireName;
        private final String description;
        private final Set<String> scopes;
        private final Map<String, String> properties;

        ReadTool(String wireName, String description, Set<String> scopes, Map<String, String> properties) {
            this.wireName = wireName;
            this.description = description;
            this.scopes = scopes;
            this.properties = properties;
        }

        boolean returnedIn(ToolEvidence evidence) {
            return wireName.equals(evidence.tool());
        }

        boolean authorized(List<String> granted) {
            return scopes.stream().allMatch(scope -> granted.contains("SCOPE_" + scope));
        }

        /** 在批次读取前采用各工具自己的精确输入约束，避免前项成功后才发现后项参数非法。 */
        private void validateArguments(String sequence, JsonNode input) {
            switch (this) {
                case SEARCH -> text(input, "query", ReferenceAnswer.MAX_QUERY_LENGTH);
                case EXACT -> {
                    String exact = text(input, "reference", GRAPH_REFERENCE_LENGTH);
                    if (!ConversationGraph.exactReferences(exact).contains(exact)) {
                        throw new ValidationException(ModelErrorCode.TOOL_ARGUMENTS_INVALID);
                    }
                }
                case GRAPH -> GraphReference.validate(sequence, text(input, "root", GRAPH_REFERENCE_LENGTH),
                        text(input, "target", GRAPH_REFERENCE_LENGTH));
                case FORMULA -> ReferenceFormula.validateInput(sequence, text(input, "knowledgeId", KNOWLEDGE_ID_LENGTH),
                        Long.toString(number(input, "version")), text(input, "label", FORMULA_LABEL_LENGTH), input.path("facts"));
                case PROJECT -> validateProject(text(input, "key", PROJECT_KEY_LENGTH), number(input, "revision"));
            }
        }

        ToolCallback definition() {
            return definition(wireName, description, properties);
        }

        ToolCallback selectionDefinition() {
            String purpose = switch (this) {
                case SEARCH -> "检索题目相关的本地知识候选。";
                case EXACT -> "读取当前发行中最相关候选的权威原文和精确引用。";
                case GRAPH -> "验证相关候选之间是否有已授权的有向关系路径。";
                default -> throw new ValidationException(ModelErrorCode.TOOL_EXECUTION_NOT_ALLOWED);
            };
            return definition(wireName, purpose, Map.of());
        }

        private static ToolCallback definition(String wireName, String purpose, Map<String, String> properties) {
            var fields = JSON.createObjectNode();
            new java.util.TreeMap<>(properties).forEach((name, type) -> fields.putObject(name).put("type", type));
            var schema = JSON.createObjectNode().put("type", "object").put("additionalProperties", false);
            schema.set("properties", fields);
            schema.set("required", JSON.valueToTree(properties.keySet().stream().sorted().toList()));
            return FunctionToolCallback.builder(wireName, (Map<String, Object> input) -> {
                throw new ValidationException(ModelErrorCode.TOOL_EXECUTION_NOT_ALLOWED);
            }).inputType(Map.class).inputSchema(schema.toString()).description(purpose).build();
        }
    }

    private static URI authorityOrigin() {
        return ReferenceAssistant.localOrigin("BIZATLAS_V2_AUTHORITY_ORIGIN", "http://127.0.0.1:18814");
    }

    /** 延迟解析独立工具路由，未选择的下游配置不影响本轮证据。 */
    record ReadOrigins(Supplier<URI> search, Supplier<URI> authority, Supplier<URI> graph) {
        ReadOrigins(URI search, URI authority, URI graph) {
            this(() -> search, () -> authority, () -> graph);
        }

        private static ReadOrigins deployed() {
            return new ReadOrigins(() -> ReferenceAssistant.localOrigin("BIZATLAS_V2_SEARCH_ORIGIN", "http://127.0.0.1:18813"),
                    AssistantReadTools::authorityOrigin,
                    () -> ReferenceAssistant.localOrigin("BIZATLAS_V2_AI_GRAPH_ORIGIN", "http://127.0.0.1:18818"));
        }
    }

    enum Status { NEEDS_INPUT, EVIDENCE, PARTIAL_EVIDENCE }
    enum Omission { MISSING, UNAVAILABLE }
    record Choice(ReadTool tool, JsonNode arguments) {}
    record Receipt(long sequence, Status status, String tool, Object evidence) {}
    record ToolEvidence(String tool, Object evidence) {}

    /** 答案需要摘录快照和偏移，独立工具保留既有精确证据响应字段。 */
    record ExactEvidence(JsonNode row, List<JsonNode> supplements, boolean focused) {
        ExactEvidence(JsonNode row) {
            this(row, List.of(), false);
        }

        @JsonValue
        public ReferenceAnswer.Context context() {
            return ReferenceAnswer.Context.read(row);
        }
    }

    record ToolOmission(String tool, Omission code) {}
    record ToolBatch(long sequence, Status status, List<ToolEvidence> results,
                     @JsonInclude(JsonInclude.Include.NON_EMPTY) List<ToolOmission> omissions,
                     @JsonInclude(JsonInclude.Include.NON_NULL) AssistantModel.Usage selectionModel,
                     @JsonInclude(JsonInclude.Include.NON_NULL) LocalToolAnswer.Summary answer,
                     @JsonInclude(JsonInclude.Include.NON_NULL) String selectionFailure) {
        ToolBatch(long sequence, Status status, List<ToolEvidence> results, List<ToolOmission> omissions) {
            this(sequence, status, results, omissions, null, null, null);
        }
    }
}
