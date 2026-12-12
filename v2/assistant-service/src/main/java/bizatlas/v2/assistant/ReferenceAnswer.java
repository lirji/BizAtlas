package bizatlas.v2.assistant;

import bizatlas.contract.error.ValidationException;
import bizatlas.v2.assistant.history.SessionContextBuilder;
import bizatlas.v2.assistant.ConversationBusinessTools.ProjectInput;

import bizatlas.contract.error.InfrastructureException;
import bizatlas.contract.error.SystemException;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.stream.Stream;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonValue;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;

/** 以当前用户召回精确候选。模型解读绑定权威原文和引用，披露前复验全部输入证据。 */
final class ReferenceAnswer {
    private static final org.slf4j.Logger LOG = LoggerFactory.getLogger(ReferenceAnswer.class);
    private static final String EVIDENCE_PROMPT = "reference-search-evidence-v1";
    private static final String BUSINESS_POINTS_ENABLED = "BIZATLAS_V2_ASSISTANT_BUSINESS_POINTS_ENABLED";
    /** 词法补充仅适用于原本也无法调用全文向量的用户。 */
    private static final String SEARCH_EMBEDDING_SCOPE = "SCOPE_search.embedding.openai";
    private static final int MAX_RESULTS = 4;
    private static final String DESIGN_PROMPT = "reference-product-design-v1";
    private static final String PLANNING_PROMPT = "reference-system-planning-v1";
    private static final int MAX_SELECTED = 3;
    private static final int MAX_POINTS = 2;
    private static final int MAX_POINT_LENGTH = 100;
    private static final Duration EVIDENCE_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration SUPPLEMENT_RECHECK_TIMEOUT = Duration.ofSeconds(2);
    static final int MAX_QUERY_LENGTH = 128;
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Map<String, Object> POSITION = Map.of("type", "integer", "minimum", 1, "maximum", MAX_RESULTS);
    private static final Map<String, Object> POSITIONS = Map.of("type", "array", "maxItems", MAX_SELECTED, "items", POSITION);
    private static final Map<String, Object> EVIDENCE_SCHEMA = Map.of("type", "object", "additionalProperties", false,
            "required", List.of("positions"), "properties", Map.of("positions", POSITIONS));
    private static final Map<String, Object> POINT = Map.of("type", "object", "additionalProperties", false,
            "required", List.of("position", "text", "quoteNumber"), "properties", Map.of("position", POSITION,
                    "text", Map.of("type", "string", "maxLength", MAX_POINT_LENGTH),
                    "quoteNumber", Map.of("type", "integer", "minimum", 1)));
    private static final Map<String, Object> ANSWER_SCHEMA = Map.of("type", "object", "additionalProperties", false,
            "required", List.of("positions", "points"), "properties",
            Map.of("positions", POSITIONS, "points", Map.of("type", "array", "maxItems", MAX_POINTS, "items", POINT)));

    private ReferenceAnswer() {}

    /** 问答可以携带本轮用户选择的精确知识，工具入口保留原有单字段约定。 */
    static Query readQuery(InputStream body, boolean allowKnowledgeReference) throws IOException {
        var input = JSON.reader().with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
                .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(ReferenceAssistant.boundedUtf8(body, 4096));
        if (input == null || !input.isObject() || !input.path("question").isTextual()
                || input.size() != (allowKnowledgeReference && input.has("knowledgeReference") ? 2 : 1)) {
            throw new ValidationException(AssistantErrorCode.QUESTION_REQUIRED);
        }
        String question = ReferenceAssistant.question(input.path("question").asText());
        if (question.length() > MAX_QUERY_LENGTH) {
            throw new ValidationException(AssistantErrorCode.SEARCH_QUESTION_TOO_LONG);
        }
        return new Query(question, knowledgeReference(input));
    }

    /** 精确引用按现有知识键约束解析，不信任浏览器所见的标题或正文。 */
    static String knowledgeReference(JsonNode input) {
        if (!input.has("knowledgeReference")) return null;
        var reference = input.path("knowledgeReference");
        var id = reference.path("knowledgeId");
        var version = reference.path("version");
        if (!reference.isObject() || reference.size() != 2 || !id.isTextual() || !version.isIntegralNumber()) {
            throw new ValidationException(AssistantErrorCode.QUESTION_REQUIRED);
        }
        String exact = id.asText() + "@" + version.asText();
        if (!ConversationGraph.exactReferences(exact).equals(List.of(exact))) {
            throw new ValidationException(AssistantErrorCode.QUESTION_REQUIRED);
        }
        return exact;
    }

    record Query(String question, String knowledgeReference) {}

    /** 检索、知识正文与生成后检查均沿用调用者 JWT，令牌不进入模型输入。 */
    static Receipt answer(long sequence, String question, String token) throws Exception {
        return answer(sequence, question, token, state -> {});
    }

    /** 状态回调仅交付阶段编码，证据需要等最终权威复验。 */
    static Receipt answer(long sequence, String question, String token, ProgressSink progress) throws Exception {
        return answer(sequence, question, token, List.of(), progress);
    }

    /** 追问可使用已授权会话自己的先前问题，旧回答内容不进入新模型请求。 */
    static Receipt answer(long sequence, String question, String token, List<String> previous, ProgressSink progress) throws Exception {
        return answer(sequence, question, token, previous, progress, false, false, usage -> {});
    }

    /** 供应商外传授权来自当前请求。证据保留在当前发行，模型不可用时可交付精确检索回执。 */
    static Receipt answer(long sequence, String question, String token, List<String> previous, ProgressSink progress,
                          boolean externalAuthorized, boolean streaming, Consumer<AssistantModel.Usage> recordUsage) throws Exception {
        return answer(sequence, question, token, previous, SessionContextBuilder.Context.empty(), progress, externalAuthorized, streaming, recordUsage,
                List.of(), null, AssistantModelRouter.Selection.AUTO, AssistantModelRouter.WorkMode.QUESTION, null, false, null);
    }

    /** 普通问答和回合使用同一个调用者，规划、计算分别核对既有作用域。 */
    static Receipt answer(long sequence, String question, Jwt caller, List<String> previous, ProgressSink progress,
                          boolean streaming, Consumer<AssistantModel.Usage> recordUsage) throws Exception {
        return answer(sequence, question, caller, previous, progress, streaming, recordUsage, AssistantModelRouter.Selection.AUTO, AssistantModelRouter.WorkMode.QUESTION);
    }

    /** 临时问答和保存回合共用一次性的精确知识输入。 */
    static Receipt answer(long sequence, Query query, Jwt caller, ProgressSink progress, boolean streaming,
                          Consumer<AssistantModel.Usage> recordUsage) throws Exception {
        return answer(sequence, query.question(), caller, List.of(), SessionContextBuilder.Context.empty(), progress,
                streaming, recordUsage, AssistantModelRouter.Selection.AUTO, AssistantModelRouter.WorkMode.QUESTION,
                null, false, query.knowledgeReference());
    }

    /** 显式选择仅改变供应商偏好，当前调用者授权和精确证据检查继续生效。 */
    static Receipt answer(long sequence, String question, Jwt caller, List<String> previous, ProgressSink progress,
                          boolean streaming, Consumer<AssistantModel.Usage> recordUsage, AssistantModelRouter.Selection modelSelection,
                          AssistantModelRouter.WorkMode mode)
            throws Exception {
        return answer(sequence, question, caller, previous, SessionContextBuilder.Context.empty(), progress, streaming, recordUsage, modelSelection, mode, null);
    }

    /** 会话上下文只影响本机取证。当前精确发行与权限沿原用例复验，派生输入不送给外部模型。 */
    static Receipt answer(long sequence, String question, Jwt caller, List<String> previous, SessionContextBuilder.Context context,
                          ProgressSink progress, boolean streaming, Consumer<AssistantModel.Usage> recordUsage,
                          AssistantModelRouter.Selection modelSelection, AssistantModelRouter.WorkMode mode, ProjectInput selectedProject) throws Exception {
        return answer(sequence, question, caller, previous, context, progress, streaming, recordUsage, modelSelection, mode, selectedProject, false);
    }

    /** 只有已开启个人续作的持久会话可以请求默认空间的项目选择。 */
    static Receipt answer(long sequence, String question, Jwt caller, List<String> previous, SessionContextBuilder.Context context,
                          ProgressSink progress, boolean streaming, Consumer<AssistantModel.Usage> recordUsage,
                          AssistantModelRouter.Selection modelSelection, AssistantModelRouter.WorkMode mode, ProjectInput selectedProject,
                          boolean discoverProject) throws Exception {
        return answer(sequence, question, caller, previous, context, progress, streaming, recordUsage, modelSelection,
                mode, selectedProject, discoverProject, null);
    }

    /** 精确知识交接必须重新授权，且上下文及派生检索留在本机。 */
    static Receipt answer(long sequence, String question, Jwt caller, List<String> previous, SessionContextBuilder.Context context,
                          ProgressSink progress, boolean streaming, Consumer<AssistantModel.Usage> recordUsage,
                          AssistantModelRouter.Selection modelSelection, AssistantModelRouter.WorkMode mode, ProjectInput selectedProject,
                          boolean discoverProject, String selectedKnowledge) throws Exception {
        return answer(sequence, question, caller.getTokenValue(), previous, context, progress, AssistantModel.mayUseExternal(caller),
                streaming, recordUsage, AssistantReadTools.scopes(caller), caller, modelSelection, mode, selectedProject,
                discoverProject, selectedKnowledge);
    }

    private static Receipt answer(long sequence, String question, String token, List<String> previous, SessionContextBuilder.Context context, ProgressSink progress,
                                  boolean externalAuthorized, boolean streaming, Consumer<AssistantModel.Usage> recordUsage,
                                  List<String> scopes, Jwt caller, AssistantModelRouter.Selection modelSelection,
                                  AssistantModelRouter.WorkMode mode, ProjectInput selectedProject, boolean discoverProject,
                                  String selectedKnowledge) throws Exception {
        var search = ReferenceAssistant.localOrigin("BIZATLAS_V2_SEARCH_ORIGIN", "http://127.0.0.1:18813");
        var authority = ReferenceAssistant.localOrigin("BIZATLAS_V2_AUTHORITY_ORIGIN", "http://127.0.0.1:18814");
        try (var client = ReferenceAssistant.transport()) {
            progress.update(Stage.SEARCHING);
            if (selectedKnowledge != null) requireVisibleKnowledge(sequence, selectedKnowledge, token, client, authority);
            var missing = ReferenceAnswerScope.missingBusinessRecord(question);
            if (missing != null) {
                return missingRecord(sequence, missing, token, client, authority).withLocalAnswer(question, List.of());
            }
            if (mode == AssistantModelRouter.WorkMode.QUESTION && CouponRefundTrial.requested(question)) {
                return couponTrial(sequence, question, token, scopes, progress, client, authority).withLocalAnswer(question, List.of());
            }
            ConversationBusinessTools.Project project = null;
            if (selectedProject == null && discoverProject) {
                context = context.onlyLocal();
                if (AssistantReadTools.ReadTool.PROJECT.authorized(scopes)) {
                    var discovery = ConversationProjectMemory.identify(sequence, question, token, client);
                    selectedProject = discovery.input();
                    if (selectedProject == null) project = ConversationBusinessTools.chooseProject(discovery.options());
                }
            }
            if (selectedProject != null) {
                progress.update(Stage.BUSINESS_TOOLS);
                project = ConversationBusinessTools.project(sequence, selectedProject, scopes, token, client);
                if (project.status() == ConversationBusinessTools.Status.VERIFIED) {
                    String hint = project.goal() == null || project.goal().isBlank() ? project.title() : project.goal();
                    if (hint != null && !hint.isBlank()) {
                        context = SessionContextBuilder.withSelectedSource(context, question, mode.code, hint);
                    }
                }
            }
            var earlier = context.used() ? context.recentQuestions() : previous;
            boolean localInputs = ConversationBusinessTools.usesLocalInputs(question);
            boolean localContext = context.localOnly() || context.used() || !previous.isEmpty() || selectedProject != null
                    || selectedKnowledge != null;
            var requested = ConversationGraph.exactReferences(question);
            boolean graphRequested = ConversationGraph.requested(question);
            if (requested.isEmpty() && graphRequested && !earlier.isEmpty()) {
                requested = ConversationGraph.exactReferences(earlier.getLast());
            }
            var explicit = new LinkedHashSet<String>();
            if (selectedKnowledge != null) explicit.add(selectedKnowledge);
            if (!requested.isEmpty()) explicit.addAll(visibleReferences(sequence, requested, token, client, authority));
            var apsLoad = ConversationBusinessTools.apsLoadInput(question);
            if (apsLoad != null && AssistantReadTools.ReadTool.FORMULA.authorized(scopes)) {
                explicit.addAll(visibleReferences(sequence, List.of(apsLoad.exact()), token, client, authority));
            }
            var pinned = explicit.stream().limit(MAX_RESULTS).toList();
            String query = context.lexicalQuery(question, MAX_QUERY_LENGTH);
            if (!context.used() && !previous.isEmpty() && query.length() < MAX_QUERY_LENGTH - 1) {
                query += " " + previous.getLast();
                int end = Math.min(query.length(), MAX_QUERY_LENGTH);
                query = query.substring(0, Character.isHighSurrogate(query.charAt(end - 1)) ? end - 1 : end);
            }
            boolean localLexical = caller != null && !externalAuthorized && !localContext && !localInputs
                    && requested.isEmpty() && pinned.isEmpty()
                    && !scopes.contains(SEARCH_EMBEDDING_SCOPE) && !scopes.contains("SCOPE_search.embedding.external");
            boolean allowReserve = localLexical && mode == AssistantModelRouter.WorkMode.QUESTION && !graphRequested;
            boolean coverageEnabled = localLexical && Boolean.parseBoolean(System.getenv(AssistantEvidenceCoverage.ENABLED))
                    && !HandoffRecall.schedulingHandoff(question, ConversationGraph.systems(question));
            var coverage = coverageEnabled ? AssistantEvidenceCoverage.plan(question) : null;
            long coveragePolicy = coverage == null ? 0 : AssistantReadTools.policy(sequence, client, token, authority);
            boolean releaseRecall = allowReserve && WorkflowRecall.releaseRequested(question);
            boolean workflowRecall = allowReserve && !releaseRecall && WorkflowRecall.requested(question);
            boolean useReserve = releaseRecall || workflowRecall;
            // 用户显式指定的精确知识优先。候选窗口与首批权威读回分别限额。
            int candidateLimit = coverage != null ? AssistantEvidenceCoverage.INITIAL_CANDIDATES
                    : useReserve ? MAX_RESULTS + 1 : MAX_RESULTS;
            var candidates = new LinkedHashSet<>(pinned);
            if (pinned.size() < MAX_RESULTS && (!graphRequested || pinned.size() < 2)) {
                try {
                    candidates.addAll(localContext ? searchMemory(sequence, query, token, client, search)
                            : search(sequence, query, token, client, search,
                                    candidateLimit, localInputs || useReserve || coverage != null));
                } catch (EvidenceUnavailable failure) {
                    if (pinned.isEmpty() || failure.status < 500) throw failure;
                }
            }
            // 补查只用于无外部授权的普通问答。既有上下文、精确锚点及供应商的载荷仍走原路径。
            var focused = !externalAuthorized && !localContext && requested.isEmpty() && pinned.isEmpty()
                    ? HandoffRecall.focused(question, List.copyOf(candidates), focus -> search(sequence, focus, token, client, search,
                            AssistantReadTools.HANDOFF_SEARCH_LIMIT, true, AssistantReadTools.HANDOFF_SEARCH_TIMEOUT))
                    : List.<String>of();
            var initial = releaseRecall ? WorkflowRecall.selectRelease(List.copyOf(candidates), MAX_RESULTS)
                    : workflowRecall ? WorkflowRecall.select(List.copyOf(candidates), MAX_RESULTS)
                    : HandoffRecall.first(focused, List.copyOf(candidates), MAX_RESULTS);
            String reserve = workflowRecall && candidates.size() > MAX_RESULTS ? List.copyOf(candidates).get(MAX_RESULTS) : null;
            ConversationBusinessTools.Result tools = null;
            if (localInputs && !scopes.isEmpty()) {
                progress.update(Stage.BUSINESS_TOOLS);
                tools = ConversationBusinessTools.read(sequence, question, scopes, token, client);
            }
            if (project != null) {
                tools = new ConversationBusinessTools.Result(project, tools == null ? null : tools.formula(), null);
            }
            var primary = initial.isEmpty() ? List.<JsonNode>of()
                    : evidence(sequence, initial, token, client, authority, EVIDENCE_TIMEOUT, coveragePolicy);
            var supplement = coverage == null ? AssistantEvidenceCoverage.Supplement.empty()
                    : coverage.supplement(sequence, List.copyOf(candidates), initial, primary,
                            (focus, limit, timeout) -> search(sequence, focus, token, client, search, limit, true, timeout),
                            (pending, timeout) -> evidence(sequence, pending, token, client, authority, timeout, coveragePolicy));
            var collected = supplement.rows().isEmpty() ? primary
                    : Stream.concat(primary.stream(), supplement.rows().stream()).toList();
            if (collected.stream().noneMatch(ReferenceAnswer::usableEvidence)) {
                return new Receipt(sequence, EVIDENCE_PROMPT, Status.INSUFFICIENT_EVIDENCE, List.of(), null,
                        List.of(), null, tools, null,
                        ReferenceAnswerScope.MissingEvidence.noUsableEvidence(), null).withLocalAnswer(question, List.of());
            }
            progress.update(Stage.SELECTING_EVIDENCE);
            boolean businessPoints = mode != AssistantModelRouter.WorkMode.QUESTION || Boolean.parseBoolean(System.getenv(BUSINESS_POINTS_ENABLED));
            boolean expandedQuestion = businessPoints && mode == AssistantModelRouter.WorkMode.QUESTION;
            String answerPrompt = switch (mode) {
                case QUESTION -> ReferenceBusinessAnswer.PROMPT;
                case PRODUCT_DESIGN -> DESIGN_PROMPT;
                case SYSTEM_PLANNING -> PLANNING_PROMPT;
            };
            // 含项目或原始数值参数的问题在本地完成，旧回合的私有参数也不进入供应商提示。
            var attemptedUsage = new AtomicReference<AssistantModel.Usage>();
            var model = AssistantModelRouter.deployed().available(client, JSON, caller, externalAuthorized && !localInputs && !localContext,
                    AssistantModelRouter.Task.answer(mode, graphRequested), modelSelection, streaming, businessPoints,
                    recordUsage.andThen(attemptedUsage::set),
                    sequence + "\n" + String.join("\n", initial));
            var quotes = businessPoints && !expandedQuestion && model != null ? collected.stream()
                    .map(ReferenceBusinessAnswer::sourceQuotes).toList()
                    : List.<List<String>>of();
            var unavailable = selectedKnowledge != null ? FallbackReason.LOCAL_KNOWLEDGE_CONTEXT
                    : localContext ? FallbackReason.LOCAL_MEMORY_CONTEXT
                    : localInputs ? FallbackReason.LOCAL_INPUT
                    : externalAuthorized ? FallbackReason.MODEL_NOT_AVAILABLE : FallbackReason.MODEL_AUTHORIZATION_DENIED;
            var generated = generate(model, question, collected, quotes, answerPrompt, expandedQuestion, unavailable);
            ConversationGraph.Result graph = null;
            long graphPolicy = 0;
            if (graphRequested) {
                progress.update(Stage.GRAPH_LOOKUP);
                boolean automatic = pinned.isEmpty() && ConversationGraph.handoffRequested(question);
                if (automatic) graphPolicy = AssistantReadTools.policy(sequence, client, token, authority);
                var endpoints = requested.isEmpty() || selectedKnowledge != null && pinned.size() < 2
                        ? List.copyOf(candidates) : pinned;
                graph = ConversationGraph.read(sequence, endpoints, token, client, automatic, focused);
            }
            progress.update(Stage.VERIFYING_SOURCES);
            long verifiedGraphPolicy = graph != null && graph.status() == ConversationGraph.Status.VERIFIED ? graphPolicy : 0;
            var verified = collected;
            var disclosed = collected;
            if (coveragePolicy == 0) {
                verifySources(sequence, initial, collected, token, client, authority, verifiedGraphPolicy);
            } else {
                boolean retained = verifyCoverage(sequence, initial, primary, supplement, token, client, authority,
                        coveragePolicy, verifiedGraphPolicy);
                if (!retained) verified = primary;
                if (!supplement.rows().isEmpty()) {
                    disclosed = retained ? AssistantEvidenceCoverage.forDisclosure(primary, supplement, MAX_RESULTS, question, reserve)
                            : primary;
                    // 覆盖补证只用于本机，最终仅从已复核且可披露的来源生成答点。
                    generated = generate(null, question, disclosed, List.of(), answerPrompt, expandedQuestion, unavailable);
                }
            }
            var original = disclosed;
            var selection = validateSelection(generated, original, quotes, businessPoints, expandedQuestion, question);
            var positions = selection.positions();
            if (!pinned.isEmpty() && !positions.isEmpty()) {
                var retained = new LinkedHashSet<>(fallbackPositions(pinned.size()));
                retained.addAll(positions);
                positions = List.copyOf(retained);
            }
            var returned = positions.stream().map(position -> Context.read(original.get(position - 1))).toList();
            var status = returned.isEmpty() ? Status.INSUFFICIENT_EVIDENCE
                    : selection.fallback() != null ? Status.RETRIEVAL_ONLY : Status.REFERENCES;
            var points = selection.points();
            String prompt = businessPoints && (selection.fallback() == null || !points.isEmpty())
                    ? answerPrompt : EVIDENCE_PROMPT;
            if (status == Status.RETRIEVAL_ONLY && (businessPoints || selectedKnowledge != null || LocalBusinessAnswer.enabled()) && points.isEmpty()) {
                points = ReferenceBusinessAnswer.localQuestionPoints(original, question, selectedKnowledge != null,
                        !focused.isEmpty(), reserve);
            }
            if (selection.fallback() != null && LocalBusinessAnswer.enabled()) {
                points = ReferenceBusinessAnswer.omitExcludedCopies(points, verified);
            }
            // 题面的条件试算独立于模型、正式登记公式和原句答点。只对无上下文的本机普通问题给出。
            if (expandedQuestion && localInputs && !localContext && !graphRequested && tools == null
                    && pinned.isEmpty() && requested.isEmpty() && status == Status.RETRIEVAL_ONLY && !points.isEmpty()) {
                var trial = ScenarioTrial.derive(question, scopes, JSON.valueToTree(points));
                if (trial != null && returned.stream().anyMatch(item -> item.reference().equals(trial.reference()))) {
                    tools = new ConversationBusinessTools.Result(null, null, null, trial);
                }
            }
            // 模型回执中的已知 Token 仍用于对账，回退状态不冒充一次完整生成。
            var attempted = attemptedUsage.get();
            var receipt = new Receipt(sequence, prompt, status, returned, selection.usage(), points, graph, tools,
                    selection.fallback(), status == Status.INSUFFICIENT_EVIDENCE
                    ? ReferenceAnswerScope.MissingEvidence.noUsableEvidence() : null,
                    selection.fallback() != null && attempted != null && attempted.inputTokens() > 0 ? attempted : null);
            return selection.fallback() == null ? receipt : receipt.withLocalAnswer(question, original);
        }
    }

    /** 锚点不再可读时终止本轮，避免静默切换到其他卡片或发行。 */
    static void requireVisibleKnowledge(long sequence, String selected, String token, HttpClient client, URI authority)
            throws IOException, InterruptedException {
        if (visibleReferences(sequence, List.of(selected), token, client, authority).isEmpty()) {
            throw new EvidenceUnavailable(HttpStatus.NOT_FOUND.value());
        }
    }

    /** 缺少具体单据的答复仍取本次调用者的动态空间及指定发行权限，但不把问题送往检索或模型。 */
    static Receipt missingRecord(long sequence, ReferenceAnswerScope.MissingEvidence missing, String token,
                                 HttpClient client, URI authority) throws IOException, InterruptedException {
        visibleReferences(sequence, List.of(), token, client, authority);
        return new Receipt(sequence, EVIDENCE_PROMPT, Status.INSUFFICIENT_EVIDENCE, List.of(), null,
                List.of(), null, null, null, missing, null);
    }

    /** 明确的模拟试算不进入模型路由。计算所引用的权威发行和当前用途在每次结论披露前都要复核。 */
    static Receipt couponTrial(long sequence, String question, String token, List<String> scopes, ProgressSink progress,
                               HttpClient client, URI authority) throws Exception {
        progress.update(Stage.BUSINESS_TOOLS);
        if (!CouponRefundTrial.authorized(scopes)) {
            // 工具作用域不足也不能跳过动态空间和精确发行授权。
            visibleReferences(sequence, List.of(), token, client, authority);
            return trialReceipt(sequence, CouponRefundTrial.unavailable(CouponRefundTrial.Status.NOT_AUTHORIZED), List.of());
        }
        var references = List.of(CouponRefundTrial.REFERENCE);
        List<JsonNode> original;
        try {
            original = evidence(sequence, references, token, client, authority, EVIDENCE_TIMEOUT);
        } catch (EvidenceUnavailable failure) {
            if (failure.status == HttpStatus.UNAUTHORIZED.value() || failure.status == HttpStatus.FORBIDDEN.value()) throw failure;
            // 区分当前发行不存在与已获准发行仅缺该规则，前者沿原 HTTP 404 契约返回。
            if (failure.status == HttpStatus.NOT_FOUND.value()) visibleReferences(sequence, List.of(), token, client, authority);
            return trialReceipt(sequence, CouponRefundTrial.unavailable(CouponRefundTrial.Status.UNAVAILABLE), List.of());
        } catch (IOException unavailable) {
            return trialReceipt(sequence, CouponRefundTrial.unavailable(CouponRefundTrial.Status.UNAVAILABLE), List.of());
        }
        var source = original.getFirst();
        if (!CouponRefundTrial.supports(source)) {
            return trialReceipt(sequence, CouponRefundTrial.unavailable(CouponRefundTrial.Status.UNAVAILABLE), List.of());
        }
        var trial = CouponRefundTrial.calculate(question, source.path("reference"));
        progress.update(Stage.VERIFYING_SOURCES);
        verifySources(sequence, references, original, token, client, authority, 0);
        return trialReceipt(sequence, trial, List.of(Context.read(source)));
    }

    private static Receipt trialReceipt(long sequence, CouponRefundTrial.Trial trial, List<Context> evidence) {
        var status = trial.status() == CouponRefundTrial.Status.CALCULATED ? Status.REFERENCES : Status.INSUFFICIENT_EVIDENCE;
        return new Receipt(sequence, CouponRefundTrial.VERSION, status, evidence, null, List.of(), null,
                new ConversationBusinessTools.Result(null, null, trial), null, null, null);
    }

    /** 完整候选必须与首次读取一致。自动图谱还需复验共同策略，关系变动未必改变节点正文。 */
    static void verifySources(long sequence, List<String> references, List<JsonNode> original, String token,
                              HttpClient client, URI authority, long graphPolicy) throws Exception {
        verifyEvidence(sequence, references, original, token, client, authority, EVIDENCE_TIMEOUT, 0);
        if (graphPolicy > 0 && graphPolicy != AssistantReadTools.policy(sequence, client, token, authority)) {
            throw new GraphExplanation.SourceChanged();
        }
    }

    /** 双批证据及已采用的自动图谱要共享取证时的修订，复验仍遵守单次四张及共同截止时间。 */
    static boolean verifyCoverage(long sequence, List<String> initial, List<JsonNode> primary,
                               AssistantEvidenceCoverage.Supplement supplement, String token, HttpClient client,
                               URI authority, long policy, long graphPolicy) throws IOException, InterruptedException {
        if (graphPolicy > 0 && graphPolicy != policy) throw new GraphExplanation.SourceChanged();
        long deadline = System.nanoTime() + EVIDENCE_TIMEOUT.toNanos();
        verifyEvidence(sequence, initial, primary, token, client, authority, EVIDENCE_TIMEOUT, policy);
        if (supplement.references().isEmpty()) return true;
        try {
            verifyEvidence(sequence, supplement.references(), supplement.rows(), token, client, authority,
                    remaining(deadline), policy);
            return true;
        } catch (EvidenceUnavailable unavailable) {
            if (unavailable.status < 500) throw unavailable;
        } catch (IOException unavailable) {
            // 辅助批次终验失联后，丢弃辅助来源，仅在当前策略仍一致时保留首批。
        }
        if (policy != AssistantReadTools.policy(sequence, client, token, authority, remaining(deadline))) {
            throw new GraphExplanation.SourceChanged();
        }
        return false;
    }

    private static Duration remaining(long deadline) throws HttpTimeoutException {
        long nanos = deadline - System.nanoTime();
        if (nanos <= 0) throw new HttpTimeoutException(AssistantErrorCode.UPSTREAM_RECEIPT_INCOMPLETE.message());
        return Duration.ofNanos(Math.min(nanos, SUPPLEMENT_RECHECK_TIMEOUT.toNanos()));
    }

    private static void verifyEvidence(long sequence, List<String> references, List<JsonNode> original, String token,
                                       HttpClient client, URI authority, Duration timeout, long policy)
            throws IOException, InterruptedException {
        if (references.isEmpty()) return;
        try {
            if (!original.equals(evidence(sequence, references, token, client, authority, timeout, policy))) {
                throw new GraphExplanation.SourceChanged();
            }
        } catch (EvidenceUnavailable changed) {
            if (changed.status == HttpStatus.NOT_FOUND.value()) throw new GraphExplanation.SourceChanged();
            throw changed;
        }
    }

    /** 标题或截到一半的唯一句子不能作为生成业务结论的原文。 */
    private static boolean usableEvidence(JsonNode source) {
        return ReferenceBusinessAnswer.hasCompleteExcerpt(source);
    }

    private static List<String> visibleReferences(long sequence, List<String> requested, String token, HttpClient client,
                                                  URI authority) throws IOException, InterruptedException {
        var endpoint = authority.resolve("/api/v2/knowledge/reference/releases/" + sequence + "/memberships/verify");
        byte[] payload = JSON.writeValueAsBytes(Map.of("references", requested));
        var result = read(client, request(endpoint, token).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(payload)).build());
        var members = result.path("members");
        var release = result.path("sequence");
        var epoch = result.path("policyEpoch");
        if (!release.isIntegralNumber() || !release.canConvertToLong() || release.asLong() != sequence
                || !epoch.isIntegralNumber() || !epoch.canConvertToLong() || epoch.asLong() < 1
                || !members.isArray() || members.size() > requested.size()) {
            throw new InfrastructureException(AssistantErrorCode.AUTHORITY_EVIDENCE_MISMATCH);
        }
        var visible = new HashSet<String>();
        for (var member : members) {
            var exact = reference(member);
            if (member.path("sequence").asLong() != sequence || !requested.contains(exact) || !visible.add(exact)) {
                throw new InfrastructureException(AssistantErrorCode.AUTHORITY_EVIDENCE_MISMATCH);
            }
        }
        return requested.stream().filter(visible::contains).toList();
    }

    /** 供应商失败仅反馈公开分类，实际用量仍由模型接入回调计量。 */
    static Generation generate(AssistantModel model, String question, List<JsonNode> original, List<List<String>> quotes,
                               String answerPrompt, boolean expandedQuestion, FallbackReason unavailable) throws Exception {
        if (original.stream().noneMatch(ReferenceAnswer::usableEvidence)
                || model != null && !quotes.isEmpty() && quotes.stream().allMatch(List::isEmpty)) {
            return Generation.fallback(FallbackReason.EVIDENCE_EXCERPT_INCOMPLETE);
        }
        if (model == null) return Generation.fallback(unavailable);
        var offered = expandedQuestion ? original.stream().map(source -> ReferenceBusinessAnswer.applicablePassages(source, question)).toList()
                : List.<List<ReferenceBusinessAnswer.Passage>>of();
        var promptQuotes = expandedQuestion
                ? offered.stream().map(source -> source.stream().map(ReferenceBusinessAnswer.Passage::text).toList()).toList()
                : quotes;
        if (expandedQuestion && promptQuotes.stream().allMatch(List::isEmpty)) {
            // 摘录仍可核对，但全部原句不适合直接作答时无需消耗一次模型调用。
            boolean completeExcerpt = original.stream().anyMatch(source -> !ReferenceBusinessAnswer.sourceQuotes(source).isEmpty());
            return Generation.fallback(completeExcerpt ? FallbackReason.EXAMPLE_SCOPE_MISMATCH
                    : FallbackReason.EVIDENCE_EXCERPT_INCOMPLETE);
        }
        boolean points = expandedQuestion || !quotes.isEmpty();
        var excerpts = new ArrayList<Map<String, Object>>();
        for (int index = 0; index < original.size(); index++) {
            var item = original.get(index);
            if (!usableEvidence(item) || points && promptQuotes.get(index).isEmpty()) continue;
            String title = item.path("title").asText();
            excerpts.add(points ? Map.of("number", index + 1, "title", title, "quotes", promptQuotes.get(index))
                    : Map.of("number", index + 1, "title", title, "excerpt", item.path("excerpt").asText()));
        }
        var input = Map.of("question", question, "candidates", excerpts);
        var schema = expandedQuestion ? ReferenceBusinessAnswer.SCHEMA : points ? ANSWER_SCHEMA : EVIDENCE_SCHEMA;
        try {
            var completion = model.structured(ReferenceAssistant.prompt(points ? answerPrompt : EVIDENCE_PROMPT),
                    JSON.writer().with(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS).writeValueAsString(input), schema);
            return new Generation(completion, null, offered);
        } catch (SystemException failure) {
            String cause = failure.getCause() == null ? failure.getClass().getSimpleName()
                    : failure.getCause().getClass().getSimpleName();
            LOG.warn("助手回退到检索证据，原因 {}，异常类别 {}", failure.error().code(), cause);
            return Generation.fallback(FallbackReason.forModelFailure(failure));
        }
    }

    /** 编号和每条解读都经过校验，再决定是否可标记模型回答。合法的空结构表示没有直接依据。 */
    static Selection validateSelection(Generation generation, List<JsonNode> original, List<List<String>> quotes,
                                       boolean businessPoints, boolean expandedQuestion, String question) {
        var completion = generation.completion();
        if (completion == null) {
            if (original.stream().noneMatch(ReferenceAnswer::usableEvidence)) {
                return new Selection(List.of(), List.of(), null, FallbackReason.EVIDENCE_EXCERPT_INCOMPLETE);
            }
            return new Selection(fallbackPositions(original.size()), List.of(), null, generation.fallback());
        }
        try {
            var raw = completion.json();
            var positions = selected(raw, original.size(), businessPoints, expandedQuestion);
            if (positions.stream().anyMatch(position -> !usableEvidence(original.get(position - 1)))) {
                return invalidOutput(original.size());
            }
            if (!businessPoints) return new Selection(positions, List.of(), completion.usage(), null);
            var points = expandedQuestion ? ReferenceBusinessAnswer.verifiedPoints(raw.path("points"), positions, original, generation.offered())
                    : verifiedPoints(raw.path("points"), positions, original, quotes);
            if (points == null || points.isEmpty() != positions.isEmpty()) {
                return invalidOutput(original.size());
            }
            var applicable = points.stream().filter(point -> !AnswerExampleScope.mismatched(question, point.quote())).toList();
            if (applicable.size() != points.size()) {
                // 普通问答的独立原句仍可供核对。回退状态和尝试回执避免把部分证据标成完整生成。
                return new Selection(fallbackPositions(original.size()), expandedQuestion ? applicable : List.of(),
                        null, FallbackReason.EXAMPLE_SCOPE_MISMATCH);
            }
            return new Selection(positions, points, completion.usage(), null);
        } catch (InfrastructureException malformedSelection) {
            LOG.warn("助手回退到检索证据，原因 {}", malformedSelection.error().code());
            return invalidOutput(original.size());
        }
    }

    private static Selection invalidOutput(int candidates) {
        return new Selection(fallbackPositions(candidates), List.of(), null, FallbackReason.MODEL_INVALID_OUTPUT);
    }

    private static List<Integer> fallbackPositions(int candidates) {
        return java.util.stream.IntStream.rangeClosed(1, candidates).boxed().toList();
    }

    static List<String> search(long sequence, String question, String token, HttpClient client, URI origin, int limit)
            throws IOException, InterruptedException {
        return search(sequence, question, token, client, origin, limit, false);
    }

    /** 本地取证调用可显式禁用查询向量出站，沿用当前调用者的词法检索权限。 */
    static List<String> search(long sequence, String question, String token, HttpClient client, URI origin, int limit,
                               boolean lexicalOnly) throws IOException, InterruptedException {
        return search(sequence, question, token, client, origin, limit, lexicalOnly, null);
    }

    /** 本机交接补查有独立短预算，并明确禁用查询向量。 */
    static List<String> search(long sequence, String question, String token, HttpClient client, URI origin, int limit,
                               boolean lexicalOnly, Duration timeout) throws IOException, InterruptedException {
        String path = "/api/v2/search/reference/releases/" + sequence + "/knowledge";
        return searchReferences(sequence, question, token, client, origin, path, limit, lexicalOnly, timeout);
    }

    private static List<String> searchMemory(long sequence, String question, String token, HttpClient client, URI origin)
            throws IOException, InterruptedException {
        String path = "/internal/v2/search/reference/releases/" + sequence + "/knowledge";
        return searchReferences(sequence, question, token, client, origin, path, MAX_RESULTS, true, null);
    }

    private static List<String> searchReferences(long sequence, String question, String token, HttpClient client, URI origin,
                                                 String path, int limit, boolean lexicalOnly, Duration timeout)
            throws IOException, InterruptedException {
        var target = origin.resolve(path + "?limit=" + limit + "&q=" + URLEncoder.encode(question, StandardCharsets.UTF_8)
                + (lexicalOnly ? "&lexicalOnly=true" : ""));
        var query = request(target, token).GET();
        if (timeout != null) query.timeout(timeout);
        var response = read(client, query.build());
        var rows = response.path("references");
        if (response.path("sequence").asLong() != sequence || !rows.isArray() || rows.size() > limit) {
            throw new InfrastructureException(AssistantErrorCode.SEARCH_RECEIPT_OUT_OF_SCOPE);
        }
        var references = new ArrayList<String>();
        for (var row : rows) {
            if (!row.path("version").isIntegralNumber()) {
                throw new InfrastructureException(AssistantErrorCode.SEARCH_VERSION_MISSING);
            }
            references.add(reference(row));
        }
        if (new HashSet<>(references).size() != references.size()) {
            throw new InfrastructureException(AssistantErrorCode.SEARCH_REFERENCE_DUPLICATE);
        }
        return List.copyOf(references);
    }

    static List<JsonNode> evidence(long sequence, List<String> references, String token, HttpClient client, URI origin,
                                   Duration timeout)
            throws IOException, InterruptedException {
        return evidence(sequence, references, token, client, origin, timeout, 0);
    }

    /** 多轮本机取证绑定首次策略回执，避免在不同授权快照间拼接知识。 */
    private static List<JsonNode> evidence(long sequence, List<String> references, String token, HttpClient client, URI origin,
                                           Duration timeout, long expectedPolicy)
            throws IOException, InterruptedException {
        var target = origin.resolve("/api/v2/knowledge/reference/releases/" + sequence + "/answer-evidence");
        var input = JSON.writeValueAsBytes(Map.of("references", references));
        var response = read(client, request(target, token).timeout(timeout).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(input)).build());
        var epoch = response.path("policyEpoch");
        if (expectedPolicy > 0 && (!epoch.isIntegralNumber() || !epoch.canConvertToLong() || epoch.asLong() != expectedPolicy)) {
            throw new GraphExplanation.SourceChanged();
        }
        var rows = response.path("evidence");
        if (response.path("sequence").asLong() != sequence || !rows.isArray() || rows.size() != references.size()) {
            throw new InfrastructureException(AssistantErrorCode.AUTHORITY_CANDIDATES_INCOMPLETE);
        }
        var result = new ArrayList<JsonNode>();
        for (int index = 0; index < references.size(); index++) {
            var row = rows.get(index);
            var ref = row.path("reference");
            if (ref.path("sequence").asLong() != sequence || !references.get(index).equals(reference(ref))
                    || !row.path("title").isTextual() || !row.path("excerpt").isTextual() || !row.path("truncated").isBoolean()
                    || !row.path("inputSha256").asText("").matches("[a-f0-9]{64}")) {
                throw new InfrastructureException(AssistantErrorCode.AUTHORITY_EVIDENCE_MISMATCH);
            }
            result.add(row);
        }
        return List.copyOf(result);
    }

    private static String reference(JsonNode value) throws IOException {
        String id = value.path("knowledgeId").asText("");
        String version = value.path("version").asText("");
        if (id.length() > 191 || !id.matches("[a-z][a-z0-9-]*(\\.[a-z][a-z0-9-]*)+")
                || !ReferenceAssistant.validExactNumber(version)) {
            throw new InfrastructureException(AssistantErrorCode.AUTHORITY_REFERENCE_INVALID);
        }
        return id + "@" + version;
    }

    private static List<Integer> selected(JsonNode value, int candidates, boolean businessAnswer, boolean expandedQuestion)
            throws InfrastructureException {
        var positions = value.path("positions");
        int allowedFields = businessAnswer ? 2 : 1;
        int limit = expandedQuestion ? ReferenceBusinessAnswer.MAX_SELECTED : MAX_SELECTED;
        if (value.size() != allowedFields || businessAnswer && !value.path("points").isArray()
                || !positions.isArray() || positions.size() > limit) {
            throw new InfrastructureException(ModelErrorCode.EVIDENCE_SELECTION_INVALID);
        }
        var result = new ArrayList<Integer>();
        for (var item : positions) {
            int position = item.asInt(0);
            if (!item.isIntegralNumber() || !item.canConvertToInt() || position < 1 || position > candidates || result.contains(position)) {
                throw new InfrastructureException(ModelErrorCode.EVIDENCE_ID_UNKNOWN);
            }
            result.add(position);
        }
        return result;
    }

    /** 设计和规划答点也只披露完整原句。模型文本保留为供应商协议输入校验，不能替换权威原文。 */
    static List<AnswerPoint> verifiedPoints(JsonNode points, List<Integer> selected, List<JsonNode> evidence,
                                            List<List<String>> quotes) {
        if (!points.isArray() || points.size() > MAX_POINTS) {
            return List.of();
        }
        var result = new ArrayList<AnswerPoint>();
        var used = new HashSet<List<Integer>>();
        for (var point : points) {
            var position = point.path("position");
            var quoteNumber = point.path("quoteNumber");
            int index = position.asInt(0);
            int quoteIndex = quoteNumber.asInt(0);
            var text = point.path("text").asText("").strip();
            if (point.size() != 3 || !position.isIntegralNumber() || !position.canConvertToInt()
                    || !selected.contains(index) || !quoteNumber.isIntegralNumber() || !quoteNumber.canConvertToInt()
                    || quoteIndex < 1 || quoteIndex > quotes.get(index - 1).size() || !used.add(List.of(index, quoteIndex))
                    || !point.path("text").isTextual() || text.isEmpty() || text.codePointCount(0, text.length()) > MAX_POINT_LENGTH) {
                return List.of();
            }
            String quote = quotes.get(index - 1).get(quoteIndex - 1);
            if (!ReferenceBusinessAnswer.preservesAmountMeaning(quote, text)) return List.of();
            result.add(new AnswerPoint(quote, quote,
                    evidence.get(index - 1).path("reference"), null, null));
        }
        return List.copyOf(result);
    }

    private static HttpRequest.Builder request(URI endpoint, String token) {
        return HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(10)).header("Authorization", "Bearer " + token);
    }

    private static JsonNode read(HttpClient client, HttpRequest request) throws IOException, InterruptedException {
        var response = AssistantHttpBody.read(client, request, 64 * 1024);
        if (response.statusCode() != 200) {
            throw new EvidenceUnavailable(response.statusCode());
        }
        var parsed = JSON.readTree(new String(response.body(), StandardCharsets.UTF_8));
        if (parsed == null || !parsed.isObject()) {
            throw new InfrastructureException(AssistantErrorCode.UPSTREAM_RECEIPT_INCOMPLETE);
        }
        return parsed;
    }

    static final class EvidenceUnavailable extends IOException {
        final int status;

        EvidenceUnavailable(int status) {
            super("助手检索证据不可用");
            this.status = status;
        }
    }

    enum Status { REFERENCES, RETRIEVAL_ONLY, INSUFFICIENT_EVIDENCE }
    enum Stage { SEARCHING, BUSINESS_TOOLS, SELECTING_EVIDENCE, GRAPH_LOOKUP, VERIFYING_SOURCES }

    /** 降级码是公开的稳定响应值，供应商响应和部署细节不进入回执。 */
    enum FallbackReason {
        LOCAL_INPUT("LOCAL_INPUT"),
        LOCAL_KNOWLEDGE_CONTEXT("LOCAL_KNOWLEDGE_CONTEXT"),
        LOCAL_MEMORY_CONTEXT("LOCAL_MEMORY_CONTEXT"), MODEL_NOT_AVAILABLE("MODEL_NOT_AVAILABLE"),
        MODEL_AUTHORIZATION_DENIED("MODEL_AUTHORIZATION_DENIED"), MODEL_BUDGET_EXHAUSTED("MODEL_BUDGET_EXHAUSTED"),
        MODEL_BUDGET_UNAVAILABLE("MODEL_BUDGET_UNAVAILABLE"), MODEL_INVALID_OUTPUT("MODEL_INVALID_OUTPUT"),
        MODEL_UNAVAILABLE("MODEL_UNAVAILABLE"), EVIDENCE_EXCERPT_INCOMPLETE("EVIDENCE_EXCERPT_INCOMPLETE"),
        EXAMPLE_SCOPE_MISMATCH("EXAMPLE_SCOPE_MISMATCH");

        private final String code;

        FallbackReason(String code) {
            this.code = code;
        }

        @JsonValue
        String code() {
            return code;
        }

        private static FallbackReason forModelFailure(SystemException failure) {
            if (failure.error() instanceof ModelErrorCode code) {
                return switch (code) {
                    case MODEL_DISPATCH_DENIED -> MODEL_AUTHORIZATION_DENIED;
                    case MODEL_BUDGET_EXHAUSTED -> MODEL_BUDGET_EXHAUSTED;
                    case MODEL_BUDGET_UNAVAILABLE -> MODEL_BUDGET_UNAVAILABLE;
                    case STRUCTURED_OUTPUT_INVALID, RESPONSE_LIMIT_EXCEEDED -> MODEL_INVALID_OUTPUT;
                    default -> MODEL_UNAVAILABLE;
                };
            }
            return MODEL_UNAVAILABLE;
        }
    }

    interface ProgressSink { void update(Stage state) throws IOException; }
    /** 普通问答保留实际发送的原句区间，使供应商序号无法指回未发送的算例。 */
    record Generation(AssistantModel.Completion completion, FallbackReason fallback,
                      List<List<ReferenceBusinessAnswer.Passage>> offered) {
        private static Generation fallback(FallbackReason reason) {
            return new Generation(null, reason, List.of());
        }
    }
    record Selection(List<Integer> positions, List<AnswerPoint> points, AssistantModel.Usage usage, FallbackReason fallback) {}
    record Context(JsonNode reference, String title, String excerpt, boolean truncated,
                   @JsonInclude(JsonInclude.Include.NON_NULL) JsonNode answerPointExclusions) {
        static Context read(JsonNode item) {
            return new Context(item.path("reference"), item.path("title").asText(), item.path("excerpt").asText(),
                    item.path("truncated").asBoolean(), item.hasNonNull("answerPointExclusions")
                    ? item.path("answerPointExclusions") : null);
        }
    }

    /** 解读和原文分别保留。v2 定位来自同一权威摘录，历史和其他模式保留原结构。 */
    record AnswerPoint(String text, String quote, JsonNode reference,
                       @JsonInclude(JsonInclude.Include.NON_NULL) ReferenceBusinessAnswer.Kind kind,
                       @JsonInclude(JsonInclude.Include.NON_NULL) ReferenceBusinessAnswer.SourceLocation sourceLocation) {}
    record Receipt(long sequence, String promptVersion, Status status, List<Context> evidence, AssistantModel.Usage model,
                   @JsonInclude(JsonInclude.Include.NON_EMPTY) List<AnswerPoint> points,
                   @JsonInclude(JsonInclude.Include.NON_NULL) ConversationGraph.Result graph,
                   @JsonInclude(JsonInclude.Include.NON_NULL) ConversationBusinessTools.Result businessTools,
                   @JsonInclude(JsonInclude.Include.NON_NULL) FallbackReason fallbackReason,
                   @JsonInclude(JsonInclude.Include.NON_NULL) ReferenceAnswerScope.MissingEvidence missingEvidence,
                   @JsonInclude(JsonInclude.Include.NON_NULL) AssistantModel.Usage attemptedModelUsage,
                   @JsonInclude(JsonInclude.Include.NON_NULL) LocalBusinessAnswer.Summary businessAnswer) {
        Receipt(long sequence, String promptVersion, Status status, List<Context> evidence, AssistantModel.Usage model,
                List<AnswerPoint> points, ConversationGraph.Result graph, ConversationBusinessTools.Result businessTools,
                FallbackReason fallbackReason, ReferenceAnswerScope.MissingEvidence missingEvidence,
                AssistantModel.Usage attemptedModelUsage) {
            this(sequence, promptVersion, status, evidence, model, points, graph, businessTools,
                    fallbackReason, missingEvidence, attemptedModelUsage, null);
        }

        /** 本机综合答复只附在回退和确定性结果，供应商继续使用其独立验证协议。 */
        Receipt withLocalAnswer(String question, List<JsonNode> current) {
            if (!LocalBusinessAnswer.enabled()) return this;
            return new Receipt(sequence, promptVersion, status, evidence, model, points, graph, businessTools,
                    fallbackReason, missingEvidence, attemptedModelUsage, LocalBusinessAnswer.compose(question, this, current));
        }
    }
}
