package bizatlas.assistant;

import java.util.*;
import java.util.function.BiConsumer;
import java.util.stream.Collectors;

import com.fasterxml.jackson.annotation.JsonValue;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import bizatlas.catalog.BusinessVocabulary;
import bizatlas.common.ApiError;
import bizatlas.knowledge.AtlasRead.View;
import bizatlas.knowledge.AtlasRead;
import bizatlas.knowledge.KnowledgeErrorCode;
import bizatlas.knowledge.ExploreRead;
import bizatlas.knowledge.KnowledgeDiscovery;
import bizatlas.knowledge.ReleaseChannel;

import static bizatlas.catalog.SearchText.normalize;
import static bizatlas.common.JsonFields.fields;
import static bizatlas.common.JsonFields.strings;
import static bizatlas.common.JsonFields.textField;
import static bizatlas.common.Rows.number;
import static bizatlas.common.Rows.row;
import static bizatlas.common.Rows.string;
import static bizatlas.knowledge.AtlasRead.*;
import static bizatlas.knowledge.KnowledgeIds.ONLINE_PREFIX;

/** 业务问答只读取已发行的授权知识。模型生成与数据库读取分开，返回前复核披露范围。 */
@Service
class BusinessAssistant {
    private static final int DIRECT_LIMIT = 5;
    private static final int CONTEXT_LIMIT = 6;
    private static final int TASK_CANDIDATES = 36;
    private static final int STANDARD_BODY_LIMIT = 600;
    private static final int TASK_BODY_LIMIT = 840;
    private static final int MAX_FINDINGS = 8;
    private static final int MAX_SUPPLEMENT_CANDIDATES = 12;

    enum Task {
        LEARN("LEARN", "为不熟悉业务的人解释概念、业务价值和机制，提供阅读顺序。"),
        OPERATE("OPERATE", "整理运营角色、配置建议、异常处置和结果指标。"),
        DESIGN("DESIGN", "给出角色、功能、菜单、页面字段和交互建议。"),
        PLAN("PLAN", "给出能力边界、上下游、异常补偿、阶段与验收建议。"),
        DIAGNOSE("DIAGNOSE", "指出缺失场景、冲突规则、监控异常、诊断顺序与需要验证的条件。"),
        DEVELOP("DEVELOP", "按领域对象、接口契约、幂等、补偿、验收和可交给研发的任务组织回答。");
        final String code;
        final String direction;
        Task(String code, String direction) { this.code = code; this.direction = direction; }
        @JsonValue String code() { return code; }
    }
    enum Kind {
        COMBINATION("COMBINATION"), SUGGESTION("SUGGESTION"), GAP("GAP"), TO_VERIFY("TO_VERIFY");
        private final String code;
        Kind(String code) { this.code = code; }
        @JsonValue String code() { return code; }

        static Kind fromCode(String raw) {
            return Arrays.stream(values()).filter(kind -> kind.code.equals(raw)).findFirst()
                    .orElseThrow(IllegalArgumentException::new);
        }
    }
    enum Result {
        GENERATED("GENERATED"), RETRIEVAL_ONLY("RETRIEVAL_ONLY"), NO_MATCH("NO_MATCH");
        private final String code;
        Result(String code) { this.code = code; }
        @JsonValue String code() { return code; }
    }
    record Question(String question, Task task, Boolean allowExternal, Boolean retrieveOnly) {}
    record Reference(String reference, Ref ref, String title, String summary, String type, String evidenceStatus) {}
    record Finding(Kind kind, String text, List<String> references) {}
    record Module(String topic, String key, String label, String researchPack, List<String> references) {}
    record Answer(Result status, String reason, Context release, String model, List<Reference> knowledge,
                  List<Finding> findings, AssistantModel.Usage usage, long snapshot, List<Module> modules) {}
    record Export(long snapshot, List<Ref> refs) {}
    record Probe(boolean reachable, String reason) {}
    private record ContextItem(Reference reference, String body, List<AnalysisRules.RuleEvidence> ruleEvidence,
                               JsonNode calculationDefinition) {}
    private record Selection(long manifest, long epoch, Context release, List<ContextItem> items, List<Module> modules,
                             boolean externallyUsable) {}

    private final AtlasRead atlas;
    private final ExploreRead explore;
    private final AssistantModel model;
    private final ObjectMapper json;
    private final boolean taskEvidenceEnabled;

    BusinessAssistant(AtlasRead atlas, ExploreRead explore, AssistantModel model, ObjectMapper json, AiProperties properties) {
        this.atlas = atlas;
        this.explore = explore;
        this.model = model;
        this.json = json;
        this.taskEvidenceEnabled = properties.taskEvidenceEnabled();
    }

    AssistantModel.Status status(String login, HttpServletRequest request) {
        return atlas.open(login, request, view -> model.status());
    }

    /** 外部连通性检查同样需要显式调用者同意及当前空间管理权。 */
    Probe probe(String login, HttpServletRequest request, boolean allowExternal) {
        atlas.open(login, request, view -> {
            if (model.status().external() && (!allowExternal || !view.space().admin())) throw ApiError.forbidden();
            return view.space().id();
        });
        try {
            boolean present = model.probe();
            return new Probe(present, present ? null : "MODEL_NOT_FOUND");
        } catch (AssistantModel.Failure unavailable) {
            return new Probe(false, model.status().availability() != AssistantModel.Availability.CONFIGURED ?
                    model.status().availability().code() : unavailable.issue.code());
        }
    }

    /** 在发送前冻结引用范围；模型调用期间没有事务和数据库连接。 */
    Answer ask(String login, HttpServletRequest request, Question input) {
        return ask(login, request, input, null, List.of());
    }

    Answer ask(String login, HttpServletRequest request, Question input, BiConsumer<String, Object> events, List<String> earlier) {
        if (input == null || input.question() == null || input.question().isBlank() || input.question().length() > 1600
                || input.task() == null) throw ApiError.invalid(AssistantErrorCode.INVALID_QUESTION);
        var configuration = model.status();
        boolean allowExternal = Boolean.TRUE.equals(input.allowExternal());
        boolean retrieveOnly = Boolean.TRUE.equals(input.retrieveOnly());
        boolean requestExternal = !retrieveOnly && configuration.external() && allowExternal
                && configuration.availability() == AssistantModel.Availability.CONFIGURED;
        // 外发仍使用原有许可范围。仅本机试验可在检索或回答中对照扩展取证。
        boolean taskMode = taskEvidenceEnabled && !configuration.external() && input.task() != Task.LEARN;
        boolean expand = taskMode && request.getParameterValues("source") == null;
        boolean taskAnswer = expand && !retrieveOnly && configuration.availability() == AssistantModel.Availability.CONFIGURED;
        var selection = atlas.open(login, request, view -> {
            if (requestExternal && !view.space().admin()) throw ApiError.forbidden();
            return select(view, requestExternal, expand, input, earlier);
        });
        var references = selection.items().stream().map(ContextItem::reference).toList();
        if (events != null) fresh(login, request, selection, () -> events.accept("context",
                row("release", selection.release(), "knowledge", references)));
        if (references.isEmpty()) return fallback(selection, Result.NO_MATCH, "NO_EVIDENCE", references);
        if (retrieveOnly) {
            return fallback(selection, Result.RETRIEVAL_ONLY, "USER_RETRIEVAL_ONLY", references);
        }
        if (configuration.availability() != AssistantModel.Availability.CONFIGURED) {
            return fallback(selection, Result.RETRIEVAL_ONLY, configuration.availability().code(), references);
        }
        if (configuration.external() && !allowExternal) {
            return fallback(selection, Result.RETRIEVAL_ONLY, "CONSENT_REQUIRED", references);
        }
        if (requestExternal && !selection.externallyUsable()) {
            return fallback(selection, Result.RETRIEVAL_ONLY, "EXTERNAL_CONTEXT_RESTRICTED", references);
        }

        Answer result;
        try {
            var context = selection.items().stream().map(item -> {
                var reference = item.reference();
                return row("reference", reference.reference(), "title", reference.title(), "summary", reference.summary(),
                        "type", reference.type(), "sourceStatus", "探索候选", "body", item.body());
            }).toList();
            var inputContext = row("task", input.task().direction, "question", input.question().strip(), "context", context);
            if (!configuration.external()) {
                if (!earlier.isEmpty()) inputContext.put("priorUserQuestions", earlier);
                if (!selection.modules().isEmpty()) inputContext.put("researchModules", selection.modules());
            }
            var ruleEvidence = selection.items().stream().map(ContextItem::ruleEvidence).filter(group -> !group.isEmpty()).toList();
            var evidence = selection.items().stream().filter(item -> item.calculationDefinition() != null
                            && item.calculationDefinition().isObject())
                    .map(item -> new BusinessCalculations.Evidence(item.reference().reference(), item.calculationDefinition())).toList();
            var calculations = BusinessCalculations.calculate(evidence, input.question());
            if (taskAnswer) {
                // 复算依据和流程判定只进入本机生成输入。外发继续使用原有公开摘要和题目。
                inputContext.put("calculationEvidence", calculations);
                var types = references.stream().map(Reference::type).collect(Collectors.toUnmodifiableSet());
                inputContext.put("missingEvidenceTypes", AssistantEvidence.missing(input.task(), types));
                inputContext.put("ruleEvidence", ruleEvidence.stream().flatMap(List::stream).toList());
            }
            String prepared = json.writeValueAsString(inputContext);
            if (taskAnswer || !calculations.isEmpty()) {
                String prompt = taskAnswer ? PromptTemplates.TASK_ANSWER : PromptTemplates.ANSWER;
                var verified = analyze(selection, references, AnalysisRules.findings(ruleEvidence, input.question()),
                        calculations, prompt, prepared);
                fresh(login, request, selection, () -> {});
                if (events != null) for (var finding : verified.findings()) {
                    fresh(login, request, selection, () -> events.accept("finding", finding));
                }
                return verified;
            }
            var emitted = new ArrayList<Finding>();
            var parser = new FindingStream();
            AssistantModel.Answer returned = events == null ? model.generate(PromptTemplates.ANSWER, prepared)
                    : model.stream(PromptTemplates.ANSWER, prepared, fragment -> parser.append(fragment, item -> {
                        if (emitted.size() >= MAX_FINDINGS) throw invalidResponse();
                        var finding = parseFindings("{\"findings\":[" + item + "]}", references).getFirst();
                        fresh(login, request, selection, () -> events.accept("finding", finding));
                        emitted.add(finding);
                    }));
            var findings = parseFindings(returned.output(), references);
            if (emitted.size() > findings.size() || !findings.subList(0, emitted.size()).equals(emitted)) throw invalidResponse();
            result = new Answer(Result.GENERATED, null, selection.release(), configuration.model(), references, findings, returned.usage(), selection.epoch(), selection.modules());
        } catch (AssistantModel.Failure failure) {
            result = fallback(selection, Result.RETRIEVAL_ONLY, failure.issue().code(), references);
        }
        fresh(login, request, selection, () -> {});
        return result;
    }

    /** 本机分析先完成算式复算和引用检查，再逐条发送通过检查的结果。 */
    private Answer analyze(Selection selection, List<Reference> references, List<Finding> rules,
                           List<Finding> calculations, String prompt, String prepared) {
        var checked = new ArrayList<>(calculations);
        checked.addAll(rules);
        try {
            var returned = model.generate(prompt, prepared);
            var findings = new ArrayList<>(checked);
            var covered = checked.stream().map(Finding::text).collect(Collectors.toCollection(HashSet::new));
            var explanations = parseFindings(returned.output(), references).stream()
                    // 有可复算口径时，模型只补业务解释。数值由上方的确定性结果披露。
                    .filter(finding -> calculations.isEmpty() || finding.kind() != Kind.COMBINATION
                            || finding.text().codePoints().noneMatch(Character::isDigit))
                    .filter(finding -> covered.add(finding.text()))
                    .limit(MAX_FINDINGS - findings.size()).toList();
            findings.addAll(explanations);
            return new Answer(Result.GENERATED, null, selection.release(), model.status().model(), references,
                    List.copyOf(findings), returned.usage(), selection.epoch(), selection.modules());
        } catch (AssistantModel.Failure unavailable) {
            // 模型失败后仍可安全回读本轮已授权、已复算的条件和结果。
            return new Answer(Result.RETRIEVAL_ONLY, unavailable.issue().code(), selection.release(), null, references,
                    List.copyOf(checked), null, selection.epoch(), selection.modules());
        }
    }

    private void fresh(String login, HttpServletRequest request, Selection selection, Runnable disclose) {
        // 先完成可重试的授权读取，避免重试事务把同一流事件重复发送。
        atlas.open(login, request, view -> {
            if (view.epoch() != selection.epoch() || view.manifest() != selection.manifest()) throw ApiError.changed();
            return true;
        });
        disclose.run();
    }

    /** 浏览器下载前重新核对原发行、用户授权和所有引用。 */
    void verifyExport(String login, HttpServletRequest request, Export input) {
        if (input == null || input.refs() == null || input.refs().isEmpty() || input.refs().size() > CONTEXT_LIMIT) {
            throw ApiError.invalid(AssistantErrorCode.MISSING_EXPORT_EVIDENCE);
        }
        atlas.open(login, request, view -> {
            if (view.channel() != ReleaseChannel.EXPLORE || (view.context() == null || !"PINNED".equals(view.context().selection()))
                    || input.snapshot() != view.epoch()) throw ApiError.changed();
            for (Ref ref : input.refs()) {
                if (ref == null || !view.space().key().equals(ref.workspace()) || ref.id() == null
                        || view.byExactRef(ref.id() + "@" + ref.version()) == null) throw ApiError.changed();
            }
            return Boolean.TRUE;
        });
    }

    private Selection select(View view, boolean external, boolean expand, Question input, List<String> earlier) {
        if (view.channel() != ReleaseChannel.EXPLORE || view.context() == null) throw ApiError.missing();
        String[] requested = view.selectedTopics();
        var selectedTopics = new LinkedHashSet<String>();
        if (requested != null) {
            if (requested.length > 4) throw ApiError.invalid(AssistantErrorCode.TOO_MANY_TOPICS);
            for (String topic : requested) {
                if (!view.catalog().path("topics").has(topic)) throw ApiError.invalid(KnowledgeErrorCode.TOPIC_NOT_IN_RELEASE);
                selectedTopics.add(topic);
            }
        }
        String query = view.query().isBlank() ? normalize(input.question()) : view.query();
        var scopes = selectedTopics.isEmpty() ? Collections.<String>singletonList(null) : List.copyOf(selectedTopics);
        List<String> preferred = switch (input.task()) {
            case DESIGN -> List.of("UX_PATTERN", "FUNCTION", "SCENARIO", "RULE", "CHECK");
            case OPERATE -> List.of("UX_PATTERN", "RULE", "FLOW", "METRIC", "CHECK");
            case DEVELOP, DIAGNOSE -> List.of("CHECK", "RULE", "FLOW", "DOMAIN_MODEL", "ACCESS_PATTERN");
            default -> List.of("CHECK", "FLOW", "SCENARIO", "RULE", "UX_PATTERN");
        };
        var ranks = new ArrayList<List<Map<String, Object>>>();
        var intentModules = new LinkedHashSet<String>();
        for (String scope : scopes) {
            var literal = new LinkedHashMap<Long, Map<String, Object>>();
            for (String expression : KnowledgeDiscovery.expressions(query).stream().limit(4).toList()) {
                if (expression.length() > 200) continue;
                for (var card : explore.ranked(view, scope, expression).stream().limit(CONTEXT_LIMIT).toList()) {
                    literal.putIfAbsent(number(card, "vid"), card);
                }
            }
            var ranked = KnowledgeDiscovery.rank(view, scope, query, List.copyOf(literal.values()), preferred, CONTEXT_LIMIT);
            if (expand && ranked.cards().isEmpty() && view.query().isBlank()) {
                String supplemented = BusinessVocabulary.supplement(query);
                if (!supplemented.equals(query)) {
                    ranked = KnowledgeDiscovery.rank(view, scope, supplemented, List.of(), preferred, CONTEXT_LIMIT);
                }
            }
            // 只对没有独立主题的指代追问使用上一条用户问题，且仍应用本轮专题及权限。
            if (ranked.cards().isEmpty() && view.query().isBlank() && !earlier.isEmpty()
                    && query.matches("(?s).*(?:它|这[个类种]|上[面述]|刚才).*")) {
                ranked = KnowledgeDiscovery.rank(view, scope, normalize(earlier.getLast()), List.of(), preferred, CONTEXT_LIMIT);
            }
            ranks.add(ranked.cards());
            intentModules.addAll(ranked.modules());
        }

        // 并列检索按轮次混排，避免首个专题用尽全部候选位置。
        var cards = new LinkedHashMap<Long, Map<String, Object>>();
        for (int i = 0; i < DIRECT_LIMIT && cards.size() < DIRECT_LIMIT; ++i) {
            for (var ranked : ranks) {
                if (i >= ranked.size()) continue;
                var card = ranked.get(i);
                cards.putIfAbsent(number(card, "vid"), card);
                if (cards.size() == DIRECT_LIMIT) break;
            }
        }
        Set<Long> direct = Set.copyOf(cards.keySet());
        var related = new LinkedHashMap<Long, Map<String, Object>>();
        for (var edge : view.edges()) {
            if (edge.get("conditions") != null && !view.decode(edge.get("conditions")).isEmpty()) continue;
            long source = number(edge, "sourceVid");
            long target = number(edge, "targetVid");
            long neighbor = direct.contains(source) ? target : direct.contains(target) ? source : 0;
            var card = view.versionRecord(neighbor);
            if (card != null && !direct.contains(neighbor) && view.matchesFilters(card)
                    && (selectedTopics.isEmpty() || view.facets(card).getOrDefault("topic", List.of()).stream().anyMatch(selectedTopics::contains))) {
                related.putIfAbsent(neighbor, card);
            }
        }
        var extra = related.values().stream().toList();
        if (view.query().isBlank()) {
            // 仅补最后一个位置。直接命中及显式关键词导航沿用原有顺序。
            var eligible = view.cards().stream().filter(card -> !direct.contains(number(card, "vid")))
                    .filter(card -> selectedTopics.isEmpty() || view.facets(card).getOrDefault("topic", List.of())
                            .stream().anyMatch(selectedTopics::contains)).toList();
            extra = KnowledgeDiscovery.rankSupplement(view, query, preferred, related.values(), eligible);
        }
        extra.stream().limit(CONTEXT_LIMIT - cards.size()).forEach(card -> cards.putIfAbsent(number(card, "vid"), card));
        var candidates = expand
                ? taskCandidates(view, input, cards, extra.stream().limit(MAX_SUPPLEMENT_CANDIDATES).toList(), intentModules, selectedTopics)
                : List.copyOf(cards.values());
        if (candidates.isEmpty()) return new Selection(view.manifest(), view.epoch(), view.context(), List.of(), List.of(), false);
        return authorizedSelection(view, candidates, cards.keySet(), intentModules, input.task(), external, expand);
    }

    /** 研究包和补充候选参与本机任务取证，最终选择仍须通过当前发行和来源门禁。 */
    private List<Map<String, Object>> taskCandidates(View view, Question input, Map<Long, Map<String, Object>> direct,
            List<Map<String, Object>> supplementary, Set<String> modules, Set<String> topics) {
        var candidates = new LinkedHashMap<>(direct);
        var refs = direct.values().stream().map(card -> string(card, "id") + "@" + number(card, "version")).toList();
        var packs = explore.taskEvidence(view, input.question(), modules, topics, refs);
        var additional = new ArrayList<>(packs);
        additional.addAll(supplementary);
        KnowledgeDiscovery.rankTaskEvidence(view, input.question(), additional).stream().limit(TASK_CANDIDATES)
                .forEach(card -> candidates.putIfAbsent(number(card, "vid"), card));
        return KnowledgeDiscovery.rankTaskEvidence(view, input.question(), candidates.values());
    }

    /** 来源撤回会立即缩小上下文，外发仅保留有许可的公开证据摘要。 */
    private Selection authorizedSelection(View view, List<Map<String, Object>> candidates, Set<Long> direct,
                                          Set<String> modules, Task task, boolean external, boolean expand) {
        var candidateIds = candidates.stream().map(card -> number(card, "vid")).collect(Collectors.toUnmodifiableSet());
        var evidence = view.sourcePermissions(candidateIds).stream()
                .collect(Collectors.groupingBy(item -> number(item, "cardVid")));
        var readable = candidates.stream().filter(card -> evidence.getOrDefault(number(card, "vid"), List.of()).stream()
                .allMatch(source -> sourcePermitted(source.get("permitted")))).toList();
        if (expand) {
            long lead = readable.stream().mapToLong(card -> number(card, "vid")).filter(direct::contains).findFirst().orElse(0);
            readable = AssistantEvidence.choose(task, readable, direct, linkedEvidence(view, lead), CONTEXT_LIMIT);
        }
        // 外发缺少合规证据时仍返回授权的本地引用，且不构造任何待外发正文。
        boolean disclose = external && readable.stream().anyMatch(card -> evidence.containsKey(number(card, "vid")));
        var items = new ArrayList<ContextItem>();
        for (var card : readable) {
            if (disclose && !evidence.containsKey(number(card, "vid"))) continue;
            var reference = new Reference("K" + (items.size() + 1), view.ref(card), string(card, "title"),
                    bounded(string(card, "summary"), 300), string(card, "type"), "UNASSESSED");
            String body = external ? "" : localContext(view, card, expand ? TASK_BODY_LIMIT : STANDARD_BODY_LIMIT);
            var ruleEvidence = expand ? AnalysisRules.read(view, explore, card, reference) : List.<AnalysisRules.RuleEvidence>of();
            items.add(new ContextItem(reference, body, ruleEvidence, task == Task.LEARN ? null : view.calculationDefinition(card)));
        }
        return new Selection(view.manifest(), view.epoch(), view.context(), List.copyOf(items),
                disclose ? List.of() : matchingModules(view, items, modules), disclose);
    }

    private Set<Long> linkedEvidence(View view, long anchor) {
        if (anchor == 0) return Set.of();
        var linked = new HashSet<Long>();
        for (var edge : view.edges()) {
            long source = number(edge, "sourceVid");
            long target = number(edge, "targetVid");
            if (source != anchor && target != anchor) continue;
            if (edge.get("conditions") != null && !view.decode(edge.get("conditions")).isEmpty()) continue;
            linked.add(source == anchor ? target : source);
        }
        return linked;
    }

    /** 仅从已通过证据门禁的精确引用匹配当前目录中的系统和研究包。 */
    private List<Module> matchingModules(View view, List<ContextItem> items, Set<String> intentModules) {
        var refs = items.stream().map(ContextItem::reference).collect(Collectors.toMap(
                ref -> ref.ref().id() + "@" + ref.ref().version(), Reference::reference));
        if (refs.isEmpty()) return List.of();
        var matches = new ArrayList<Module>();
        for (var topic : fields(view.catalog().path("topics"))) {
            for (var group : topic.getValue().path("moduleGroups")) for (var module : group.path("modules")) {
                var shared = strings(module.path("refs")).stream().filter(refs::containsKey).map(refs::get).toList();
                String key = textField(module, "key");
                if (!shared.isEmpty() && (intentModules.contains(key) || module.has("researchPack"))) {
                    matches.add(new Module(topic.getKey(), key, textField(module, "title"), textField(module, "researchPack"), shared));
                }
            }
        }
        return matches.stream().sorted(Comparator.<Module>comparingInt(module -> intentModules.contains(module.key()) ? 0 : 1)
                .thenComparing(Comparator.<Module>comparingInt(module -> module.references().size()).reversed())
                .thenComparing(Module::key)).limit(CONTEXT_LIMIT).toList();
    }

    /** 模型同时读取正文、页面字段和插图文字标注，保留已知来源性质与可用长度。 */
    private String localContext(View view, Map<String, Object> card, int bodyLimit) {
        var text = view.decode(card.get("body"));
        var parts = new ArrayList<String>();
        parts.add(bounded(String.join("；", fields(text).stream().map(field -> field.getKey() + " " +
                (field.getValue().isTextual() ? field.getValue().asText() : field.getValue().toString())).toList()), bodyLimit));
        var example = view.reading(card).path("example");
        if (example.isObject()) {
            parts.add("构拟例 " + bounded(String.join("；", List.of(example.path("setup").asText(),
                    String.join("；", strings(example.path("steps"))), example.path("outcome").asText())), 380));
            var image = example.path("illustration");
            if (image.isObject()) parts.add("原创图标注 " + bounded(image.path("alt").asText(), 160));
        }
        var design = view.designSample(card);
        var page = new ArrayList<String>();
        for (String key : List.of("fields", "actions", "states")) {
            for (var entry : design.path(key)) if (entry.has("label")) page.add(entry.path("label").asText());
        }
        if (!page.isEmpty()) parts.add("候选页面字段和操作 " + bounded(String.join("、", page), 250));
        if (string(card, "id").startsWith(ONLINE_PREFIX)) {
            long version = number(card, "vid");
            var payload = view.publishedPayload(version);
            if (payload != null) {
                var blocks = view.decode(payload).path("blocks");
                if (blocks.isArray() && !blocks.isEmpty()) parts.add("候选区块 " + bounded(blocks.toString(), 350));
                for (var image : view.publishedIllustrations(version).stream().limit(2).toList()) {
                    parts.add("插图标注 " + bounded(image.caption() + " " + image.alt(), 150));
                }
            }
        }
        return String.join("\n", parts);
    }

    private String bounded(String value, int length) {
        if (value == null || value.length() <= length) return value;
        int end = Character.isHighSurrogate(value.charAt(length - 1)) ? length - 1 : length;
        return value.substring(0, end);
    }

    private List<Finding> parseFindings(String output, List<Reference> references) {
        try {
            return parseFindings(json.readTree(output), references);
        } catch (tools.jackson.core.JacksonException invalid) {
            throw invalidResponse();
        }
    }

    private List<Finding> parseFindings(JsonNode output, List<Reference> references) {
        try {
            var rows = output.path("findings");
            if (!rows.isArray() || rows.isEmpty() || rows.size() > MAX_FINDINGS) throw invalidResponse();
            var known = references.stream().map(Reference::reference).collect(Collectors.toUnmodifiableSet());
            var findings = new ArrayList<Finding>();
            for (var row : rows) {
                var text = row.path("text");
                var ids = row.path("references");
                Kind kind = Kind.fromCode(row.path("kind").asText());
                if (!text.isTextual() || text.asText().isBlank() || text.asText().length() > 600
                        || !ids.isArray() || ids.size() > CONTEXT_LIMIT || kind == Kind.COMBINATION && ids.isEmpty()) {
                    throw invalidResponse();
                }
                var cited = new LinkedHashSet<String>();
                for (var id : ids) {
                    if (!id.isTextual() || !known.contains(id.asText())) throw invalidResponse();
                    cited.add(id.asText());
                }
                findings.add(new Finding(kind, text.asText().strip(), List.copyOf(cited)));
            }
            return List.copyOf(findings);
        } catch (IllegalArgumentException invalid) {
            throw invalidResponse();
        }
    }

    private AssistantModel.Failure invalidResponse() {
        return new AssistantModel.Failure(AssistantModel.Issue.INVALID_MODEL_RESPONSE);
    }

    private Answer fallback(Selection selection, Result status, String reason, List<Reference> references) {
        return new Answer(status, reason, selection.release(), null, references, List.of(), null, selection.epoch(), selection.modules());
    }
}
