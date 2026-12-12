package bizatlas.v2.assistant;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.regex.Pattern;

import com.fasterxml.jackson.annotation.JsonInclude;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** 按问题组织已核验的原句、关系和试算。综合答复引用现有回执，不复制外部生成内容或业务记录。 */
public final class LocalBusinessAnswer {
    static final String VERSION = "reference-business-answer-v5";
    static final String HISTORY_MARKER = "localBusinessAnswer";
    private static final String PRESENTATION = "businessAnswer";
    private static final String ENABLED = "BIZATLAS_V2_ASSISTANT_BUSINESS_ANSWER_V5_ENABLED";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern OPERATIVE = Pattern.compile(
            "必须|应(?:当|保留|包含|进入|提供|返回|记录|复核|输出|按)|需要|需先|仅|按|先|再|能够|只|可|不得|禁止|不允许|不能|不改|不做|不替换|不推进|保留|继续|等待|使用|由.{1,24}(?:负责|处理|确认|建立|提交|返回)");
    private static final Pattern CONTINUES_CONDITION = Pattern.compile("^(?:满足上述条件|完成上述核验|上述校验通过|确认以上条件后)");
    private static final Pattern SEQUENCE = Pattern.compile("先.{1,40}再|前(?:必须|须|应|需要|先)|(?:完成|通过|确认)后|按.{1,18}(?:顺序|步骤)");
    private static final Pattern CONDITION = Pattern.compile("适用|前置|仅当|只有|满足|同一|有权|已开工|未开工|已下达|生效前");
    private static final Pattern HANDOFF_DETAIL = Pattern.compile("由.{1,20}(?:负责|提交|返回|记录|接收)|应.{0,10}(?:校验|回写|同步)|"
            + "以.{1,30}(?:为准|确认)|(?:包含|记录|返回|携带|核对).{1,36}(?:状态|编号|标识|版本|字段|时间|数量)");
    private static final Pattern BUSINESS_SCOPE = Pattern.compile("订单|计划|工序|批次|流程实例|单据|凭证|合同|审批|账期|员工|客户|"
            + "同一(?:版本|主体|记录)|原(?:请求|意图|版本|记录|回执|凭据|操作|计划|单据)|业务键|幂等键");
    private static final Pattern FOLLOW_UP = Pattern.compile("回查|查询|核验|复核|检查|确认|保留|锁定|停止|暂停|撤回|更正|冲正|隔离|审批|补偿");
    private static final Pattern TERMINAL_OUTCOME = Pattern.compile("(?:完成|成功|生效|过账|提交|到账|入账|签收|派工|发货|开工|完工|放行|退款|结算|通过|执行)");
    private static final Pattern NAMED_SYSTEM = Pattern.compile("(?<![a-zA-Z0-9])[A-Z][A-Z0-9]{1,}(?![a-zA-Z0-9])");
    private static final Pattern EXAMPLE_REQUEST = Pattern.compile("举例|举(?:一个|个)例|(?:请|用|以|看)(?:一个|个|该|这)?(?:案例|例子)|(?:本|这|该)(?:案例|示例|场景)(?:里|中)");
    private static final Pattern EXAMPLE_PASSAGE = Pattern.compile("^(?:[【\\[])?(?:构拟案例|模拟场景|示例|算例|案例)(?:[】\\]]|[：:、]|\\s)|^以[^。！？]{1,36}为例[，,：:]");
    private static final Pattern SHA256 = Pattern.compile("[a-f0-9]{64}");

    private LocalBusinessAnswer() {}

    static boolean enabled() {
        return Boolean.parseBoolean(System.getenv(ENABLED));
    }

    /** 首次披露只使用本轮已复核回执。业务答点索引指向答复原始数组。 */
    static Summary compose(String question, ReferenceAnswer.Receipt receipt, List<JsonNode> current) {
        var answer = JSON.valueToTree(receipt);
        var contexts = evidence(current);
        var points = supports(question, answer.path("points"), answer.path("evidence"), contexts);
        return assemble(question, points, pinnedExample(answer), edges(answer.path("graph")), tool(answer.path("businessTools")),
                receipt.missingEvidence() == null ? null : receipt.missingEvidence().guidance(), false);
    }

    /** 多工具结果已由调用方校验同一策略。关系保留精确边号，工具的参数和单位仍见原回执。 */
    static Summary composeTool(String question, List<ReferenceAnswer.AnswerPoint> points, List<JsonNode> contexts,
                               List<LocalToolAnswer.Relationship> relationships, Tool calculated, String missing, boolean partial) {
        var visible = JSON.valueToTree(contexts);
        var supports = supports(question, JSON.valueToTree(points), visible, evidence(contexts));
        return assemble(question, supports, "", relationships, calculated, missing, partial);
    }

    /** 历史保留组装版本和原始证据。省略综合文本及反例区间，回退旧制品时答点仍须向权威确认边界。 */
    public static JsonNode forHistory(JsonNode answer) {
        if (!(answer instanceof ObjectNode object) || !answer.has(PRESENTATION)) return answer;
        var stored = object.deepCopy();
        var presentation = stored.remove(PRESENTATION);
        if (VERSION.equals(presentation.path("version").asText())) {
            stored.putObject(HISTORY_MARKER).put("version", VERSION);
            for (var source : stored.path("evidence")) {
                if (source instanceof ObjectNode context) context.remove("answerPointExclusions");
            }
        }
        return stored;
    }

    static boolean hasHistoryMarker(JsonNode answer) {
        return VERSION.equals(answer.path(HISTORY_MARKER).path("version").asText());
    }

    /** 回放重新组装，派生文本和下标不会从历史直接披露。原句已由权威复验，图谱与工具已按当前用途复核。 */
    public static JsonNode replay(JsonNode answer, String question) {
        if (!(answer instanceof ObjectNode object) || !answer.has(HISTORY_MARKER) && !answer.has(PRESENTATION)) return answer;
        var sanitized = object.deepCopy();
        sanitized.remove(PRESENTATION);
        var marker = sanitized.remove(HISTORY_MARKER);
        if (marker == null || !hasHistoryMarker(answer)) return sanitized;
        // 原句及定位在 ReferenceBusinessAnswer.replay 中已经校验。本步只重组其仍可披露的结果。
        var points = indexed(answer.path("points"));
        String missing = answer.path("missingEvidence").path("guidance").stringValue(null);
        sanitized.set(PRESENTATION, JSON.valueToTree(assemble(question, points, pinnedExample(answer), edges(answer.path("graph")),
                tool(answer.path("businessTools")), missing, marker.path("partial").asBoolean(false))));
        return sanitized;
    }

    private static Summary assemble(String question, List<Support> points, String pinned, List<LocalToolAnswer.Relationship> edges,
                                    Tool tool, String missing, boolean partial) {
        if (missing != null && tool == null) {
            return new Summary(VERSION, Status.INSUFFICIENT_EVIDENCE, List.of(Section.unknown(Dimension.CONCLUSION, missing)));
        }
        var scoped = SourceScope.forQuestion(question, pinned);
        var applicable = points.stream().filter(scoped::businessEvidence).toList();
        var scopedEdges = edges.stream().anyMatch(edge -> scoped.neighboringSystem(edge.source()) || scoped.neighboringSystem(edge.target()))
                ? List.<LocalToolAnswer.Relationship>of() : edges;
        var groups = new EnumMap<Dimension, List<Support>>(Dimension.class);
        var requested = needs(question);
        for (var point : applicable) {
            var dimension = requested.stream().filter(need -> need.supported(point.quote()))
                    .findFirst().map(need -> need.dimension).orElseGet(() -> point.dimension(question));
            groups.computeIfAbsent(dimension, unused -> new ArrayList<>()).add(point);
        }

        var sections = new ArrayList<Section>();
        var relationship = relationship(applicable, scopedEdges);
        if (relationship != null) sections.add(relationship);
        else if (ConversationGraph.requested(question) && !scopedEdges.isEmpty()) {
            sections.add(new Section(Dimension.HANDOFF, Kind.FACT, "图谱回执确认下列精确边的方向及声明条件。",
                    List.of(), scopedEdges.stream().map(LocalToolAnswer.Relationship::ref).toList(), null));
        }
        var joined = adjacentCondition(applicable);
        if (joined != null) sections.add(joined);
        for (var dimension : Dimension.values()) {
            var group = groups.get(dimension);
            if (group != null) sections.add(Section.facts(dimension, group));
            if (dimension == Dimension.CALCULATION && tool != null) {
                sections.add(new Section(dimension, Kind.DERIVATION, tool.explanation, List.of(), List.of(), tool.code));
            }
            for (var need : requested) {
                if (need.dimension == dimension && !covered(need, question, applicable, tool, scopedEdges)) {
                    sections.add(Section.unknown(dimension, need.guidance));
                }
            }
        }
        var recommendation = requested.contains(Need.DESIGN) ? designRecommendation(applicable) : null;
        if (recommendation != null) sections.add(recommendation);
        var examples = points.stream().filter(scoped::requestedExample).map(Support::index).toList();
        if (!examples.isEmpty()) {
            sections.add(new Section(Dimension.DESIGN, Kind.REFERENCE, "可对照该案例中的做法。适用条件与实际状态需按当前业务证据核对。",
                    examples, List.of(), null));
        }
        boolean hasSupport = sections.stream().anyMatch(section -> section.kind() != Kind.UNKNOWN);
        if (sections.isEmpty()) {
            sections.add(Section.unknown(Dimension.CONCLUSION, "请补充适用场景、知识版本或可核对的原始凭据。"));
        }
        // 原句通过权威校验只说明其可披露。只有受控工具或明确端点的图谱可核验窄问题，业务条件的覆盖判断仍保守处理。
        boolean narrowlyVerifiable = requested.equals(EnumSet.of(Need.CALCULATION)) && tool != null
                || requested.equals(EnumSet.of(Need.RELATION)) && exactPath(question, scopedEdges);
        var status = !hasSupport ? Status.INSUFFICIENT_EVIDENCE
                : !partial && narrowlyVerifiable && examples.isEmpty() && sections.stream().noneMatch(section -> section.kind() == Kind.UNKNOWN)
                ? Status.VERIFIED_EVIDENCE : Status.PARTIAL_EVIDENCE;
        return new Summary(VERSION, status, List.copyOf(sections));
    }

    private static String pinnedExample(JsonNode answer) {
        // 指定知识回合以首条证据作为精确锚点。回放保留原输入的同一精确引用与回退原因。
        return "LOCAL_KNOWLEDGE_CONTEXT".equals(answer.path("fallbackReason").asText())
                ? exact(answer.path("evidence").path(0).path("reference")) : "";
    }

    private static String exact(JsonNode reference) {
        return reference.path("knowledgeId").asText() + "@" + reference.path("version").asText();
    }

    /** 案例和相邻系统原句保留可读引用。只有确切指定或明确请求的示例可进入独立参考部分。 */
    private record SourceScope(List<String> systems, List<String> explicit, String pinned, boolean exampleRequested) {
        static SourceScope forQuestion(String question, String pinned) {
            return new SourceScope(ConversationGraph.systems(question), ConversationGraph.exactReferences(question), pinned,
                    EXAMPLE_REQUEST.matcher(question).find());
        }

        boolean businessEvidence(Support point) {
            return !point.example() && !neighboringSystem(point.exact());
        }

        boolean requestedExample(Support point) {
            return point.example() && (pinned.equals(point.exact()) || explicit.contains(point.exact())
                    || exampleRequested && !neighboringSystem(point.exact()));
        }

        private boolean neighboringSystem(String exact) {
            if (systems.size() < 2 || explicit.contains(exact) || pinned.equals(exact)) return false;
            var sourceSystems = ConversationGraph.systems(exact);
            return !sourceSystems.isEmpty() && sourceSystems.stream().noneMatch(systems::contains);
        }
    }

    private static boolean covered(Need need, String question, List<Support> points, Tool tool, List<LocalToolAnswer.Relationship> edges) {
        return switch (need) {
            case CALCULATION -> tool != null;
            case RELATION -> exactPath(question, edges);
            // 知识正文可说明回执口径，但无法核定当前交易或工序已经发生的状态。
            case ACTUAL_REFUND, ACTUAL_RECORD, DESIGN -> false;
            case EXECUTION_FIELDS -> points.stream().anyMatch(point -> need.scopedSupport(question, point.quote())
                    && ExecutionField.requestedIn(question).stream().allMatch(field -> field.present(point.quote())));
            default -> points.stream().anyMatch(point -> need.scopedSupport(question, point.quote()));
        };
    }

    private static boolean exactPath(String question, List<LocalToolAnswer.Relationship> edges) {
        var endpoints = ConversationGraph.exactReferences(question);
        return endpoints.size() == 2 && !edges.isEmpty() && endpoints.getFirst().equals(edges.getFirst().source())
                && endpoints.getLast().equals(edges.getLast().target());
    }

    /** 有原句可解释的子条件可优先占用现有点数，未通过选择入口的片段不参与。 */
    static EnumSet<Need> needs(String question) {
        var requested = EnumSet.noneOf(Need.class);
        for (var need : Need.values()) if (need.applies(question)) requested.add(need);
        return requested;
    }

    /** 只组合明确的规则到操作关系。精确两端各有原句时才给出业务办理的联合核对依据。 */
    private static Section relationship(List<Support> points, List<LocalToolAnswer.Relationship> edges) {
        for (var edge : edges) {
            if (!"GOVERNS".equals(edge.type())) continue;
            var rule = points.stream().filter(point -> edge.source().equals(point.exact())).findFirst();
            var action = points.stream().filter(point -> edge.target().equals(point.exact()) && OPERATIVE.matcher(point.quote()).find()).findFirst();
            if (rule.isPresent() && action.isPresent()) {
                return new Section(Dimension.CONCLUSION, Kind.DERIVATION,
                        "有向关系把这条规则绑定到对应操作。判断操作能否适用时，将所列规则、操作要求及关系条件一并核对。",
                        List.of(rule.get().index(), action.get().index()), List.of(edge.ref()), null);
            }
        }
        return null;
    }

    /** 紧邻原句明确指代前一条条件时，可以把两条当作一个业务步骤展示。 */
    private static Section adjacentCondition(List<Support> points) {
        for (int index = 1; index < points.size(); index++) {
            var condition = points.get(index - 1);
            var action = points.get(index);
            if (action.exact().equals(condition.exact()) && action.start() == condition.end() && CONDITION.matcher(condition.quote()).find()
                    && CONTINUES_CONDITION.matcher(action.quote()).find()) {
                return new Section(Dimension.PROCEDURE, Kind.DERIVATION, "把前一条中的适用条件与其后明确承接的操作一起核对。",
                        List.of(condition.index(), action.index()), List.of(), null);
            }
        }
        return null;
    }

    /** 产品建议使用已核验的正常和异常条件作为验收输入，适用对象及阈值仍由当前设计任务确认。 */
    private static Section designRecommendation(List<Support> points) {
        var condition = points.stream().filter(point -> Need.APPLICABILITY.supported(point.quote())).findFirst();
        var exception = points.stream().filter(point -> Need.REJECTION.supported(point.quote())
                || Need.TIMEOUT.supported(point.quote()) || Need.FAILURE.supported(point.quote())).findFirst();
        if (condition.isEmpty() || exception.isEmpty() || condition.get() == exception.get()) return null;
        return new Section(Dimension.DESIGN, Kind.RECOMMENDATION,
                "建议把引用中的适用条件和异常处理各写成一条验收用例。用例需指定负责角色、可查凭据和需由业务确认的参数。",
                List.of(condition.get().index(), exception.get().index()), List.of(), null);
    }

    private static List<LocalToolAnswer.Relationship> edges(JsonNode graph) {
        return "VERIFIED".equals(graph.path("status").asText()) ? graph.path("route").path("edges").valueStream()
                .map(LocalToolAnswer.Relationship::read).toList() : List.of();
    }

    private static Tool tool(JsonNode businessTools) {
        if ("CALCULATED".equals(businessTools.path("formula").path("receipt").path("calculation").path("status").asText())
                && "VERIFIED".equals(businessTools.path("formula").path("status").asText())) return Tool.FORMULA;
        if ("CALCULATED".equals(businessTools.path("refundTrial").path("status").asText())) return Tool.REFUND_TRIAL;
        if (businessTools.path("scenarioTrial").path("lines").isArray()
                && !businessTools.path("scenarioTrial").path("lines").isEmpty()) return Tool.SCENARIO_TRIAL;
        return null;
    }

    static LinkedHashMap<JsonNode, JsonNode> evidence(List<JsonNode> sources) {
        var indexed = new LinkedHashMap<JsonNode, JsonNode>();
        for (var source : sources) indexed.put(source.path("reference"), source);
        return indexed;
    }

    /** 每条 v5 事实校验引用、原句、当前反例区间以及原始输入摘要。 */
    static boolean verifiedPoint(String question, JsonNode point, JsonNode current) {
        if (current == null || !point.path("text").equals(point.path("quote"))) return false;
        var location = point.path("sourceLocation");
        var start = location.path("startCodePoint");
        var end = location.path("endCodePoint");
        var hash = location.path("inputSha256");
        if (!start.isIntegralNumber() || !start.canConvertToInt() || !end.isIntegralNumber() || !end.canConvertToInt()
                || !SHA256.matcher(hash.asText()).matches() || !hash.equals(current.path("inputSha256"))
                || !point.path("reference").equals(current.path("reference"))) return false;
        return ReferenceBusinessAnswer.applicablePassages(current, question).stream().anyMatch(passage ->
                passage.startCodePoint() == start.asInt() && passage.endCodePoint() == end.asInt()
                        && passage.text().equals(point.path("quote").stringValue("")));
    }

    private static List<Support> supports(String question, JsonNode points, JsonNode visible, LinkedHashMap<JsonNode, JsonNode> contexts) {
        var disclosed = new HashSet<JsonNode>();
        visible.forEach(source -> disclosed.add(source.path("reference")));
        return indexed(points).stream().filter(point -> disclosed.contains(point.node().path("reference"))
                && verifiedPoint(question, point.node(), contexts.get(point.node().path("reference")))).toList();
    }

    private static List<Support> indexed(JsonNode points) {
        var result = new ArrayList<Support>();
        for (int index = 0; points.isArray() && index < points.size() && index < ReferenceBusinessAnswer.MAX_POINTS; index++) {
            var point = points.get(index);
            if (point.path("quote").isTextual() && !point.path("quote").asText().isBlank()) result.add(new Support(index, point));
        }
        return result;
    }

    enum Status { VERIFIED_EVIDENCE, PARTIAL_EVIDENCE, INSUFFICIENT_EVIDENCE }

    enum Kind { FACT, DERIVATION, RECOMMENDATION, REFERENCE, UNKNOWN }

    enum Dimension {
        CONCLUSION("可用于判断当前问题的原文依据。"),
        APPLICABILITY("办理时核对这些适用范围和前置状态。"),
        PROCEDURE("按引用所列步骤与条件办理。"),
        EXCEPTION("按异常类型核对这些已明确的约束和处理要求。"),
        RECOVERY("恢复、重试或补偿前，核对下列处理条件。"),
        HANDOFF("按引用核对上下游责任、回执和生效依据。"),
        CALCULATION("核对计算口径及适用输入。"),
        DESIGN("用下列已有规则和流程作为设计约束。");

        private final String introduction;

        Dimension(String introduction) {
            this.introduction = introduction;
        }
    }

    /** 用户可追溯计算依据。每个工具保持现有参数、口径和精确值，综合结构只提供导航。 */
    enum Tool {
        FORMULA("formula", "已按登记公式和本次给定参数复算，适用范围和单位见计算回执。"),
        REFUND_TRIAL("refundTrial", "按题设试算分摊和退款基数。应退、实退和到账金额仍须核对实际凭据。"),
        SCENARIO_TRIAL("scenarioTrial", "已按题设和引用的计算口径推算，适用假设与待确认条件见试算回执。");

        private final String code;
        private final String explanation;

        Tool(String code, String explanation) {
            this.code = code;
            this.explanation = explanation;
        }
    }

    /** 只提出题面确实要求核对的维度。短语用于组织和发现缺证，不由词语触发业务事实。 */
    enum Need {
        APPLICABILITY(Dimension.APPLICABILITY, "适用(?:条件|范围|对象)|前置(?:条件|状态)|满足什么|何时(?:才|可以|能)|在什么情况下",
                CONDITION, "仍需核对可适用的业务对象、版本、权限或前置状态。"),
        PROCEDURE(Dimension.PROCEDURE, "按什么(?:顺序|流程)|处理流程|办理步骤|先.{0,10}还是先|如何办理|怎么操作",
                SEQUENCE, "仍需核对当前场景的步骤顺序与相应完成条件。"),
        PARTIAL_REJECTION(Dimension.EXCEPTION, "局部拒绝|部分(?:拒绝|驳回)|拒绝.{0,12}(?:生效|影响)范围|未拒绝.{0,10}(?:工序|项目|记录)",
                Pattern.compile("局部拒绝|部分(?:拒绝|驳回)|仅(?:对)?[^。！？]{1,24}(?:拒绝|驳回)|未(?:被)?(?:拒绝|驳回)"),
                "仍需核对拒绝落在哪些项、拒绝后哪些仍有效，并取得其余项的处理依据。"),
        STARTED(Dimension.EXCEPTION, "已开工|已开始作业|已开始执行",
                Pattern.compile("已开工|已开始作业|已开始执行"), "仍需核对已开工时的处理依据与允许变更的范围。"),
        NOT_STARTED(Dimension.EXCEPTION, "未开工|尚未开工|尚未开始执行",
                Pattern.compile("未开工|尚未开始执行"), "仍需核对未开工时可执行的变更及其生效条件。"),
        REJECTION(Dimension.EXCEPTION, "拒绝|驳回|否决",
                Pattern.compile("拒绝|驳回|否决"), "仍需核对拒绝后的办理依据及适用状态。"),
        TIMEOUT(Dimension.EXCEPTION, "超时|无响应|响应丢失|结果未知",
                Pattern.compile("超时|无响应|回执丢失|结果不明|结果未知"), "仍需核对超时或结果未知时如何按原请求查证。"),
        FAILURE(Dimension.EXCEPTION, "失败|异常|不一致|冲突",
                Pattern.compile("失败|异常|不一致|冲突"), "仍需核对具体出错条件及该条件下的处置。"),
        DUPLICATE(Dimension.RECOVERY, "幂等|重复(?:回执|请求|操作|处理|提交)|乱序|旧回执",
                Pattern.compile("幂等|重复|乱序|旧回执|按原.{0,12}(?:键|请求)"), "仍需核对重复或乱序时使用的识别键与处理限制。"),
        RECOVERY(Dimension.RECOVERY, "补偿|补救|回滚|回退|恢复|重试",
                Pattern.compile("补偿|更正|冲正|回滚|回退|恢复|重试"), "仍需核对恢复或补偿的触发条件、办理方式和确认凭据。"),
        EXECUTION_FIELDS(Dimension.HANDOFF, "(?:逐工序|工序|作业).{0,16}(?:执行反馈|实际反馈|执行回执|实际执行)",
                Pattern.compile("工序[^。！？]{0,30}(?:实际(?:开始|结束|数量)|开工时间|完工时间)|实际(?:开始|结束|数量)[^。！？]{0,35}工序"),
                "仍需按对应订单、工序及执行版本核对权威回执，确认题目要求的实际时间、数量或状态。"),
        RECEIPT(Dimension.HANDOFF, "回执|回传|反馈|上下游|上游|下游|交接",
                HANDOFF_DETAIL, "仍需核对哪一方出具回执、凭什么字段确认处理范围或生效状态。"),
        RELATION(Dimension.HANDOFF, "有向|(?:依赖|约束|关联|图谱)关系|(?:关系|路径).{0,5}方向",
                HANDOFF_DETAIL, "仍需核对当前发行中指明起点、终点及条件的关系。"),
        CALCULATION(Dimension.CALCULATION, "试算|复算|计算.{0,20}(?:多少|结果)|(?:分摊|负荷率).{0,8}多少|公式.{0,90}[=＝]",
                OPERATIVE, "仍需补充可复算的公式、适用口径和唯一的一组输入。"),
        ACTUAL_REFUND(Dimension.CALCULATION, "实退.{0,10}多少|到账.{0,10}多少|(?:查证|给出|核定|确定)[^。！？；，]{0,20}(?:实际退款(?:金额)?|到账(?:金额)?)",
                Pattern.compile("(?!)"), "实际退款及到账结果仍需按对应的退款单和支付渠道结算凭据查证。"),
        ACTUAL_RECORD(Dimension.CONCLUSION, "(?:本次|这次|本批|这批|这笔|该笔|本单|这单|该单|该工序|这道工序|该计划)"
                + "[^，。！？；]{0,20}(?:是否(?:已经|已|实际)?|有没有|到底有没有)" + TERMINAL_OUTCOME.pattern()
                + "|(?:已经|实际|到底有没有)" + TERMINAL_OUTCOME.pattern() + "(?:了(?:吗|没)|了吗|没有)",
                Pattern.compile("(?!)"), "仍需凭对应业务记录和权威回执确认实际状态、时间或结果。"),
        DESIGN(Dimension.DESIGN, "怎么设计|如何设计|产品设计|系统设计|设计方案|验收标准",
                Pattern.compile("字段|权限|状态|校验|操作|规范|步骤|流程"), "仍需补充目标场景、角色和限制，再确定设计做法与验收条件。");

        private final Dimension dimension;
        private final Pattern question;
        private final Pattern evidence;
        private final String guidance;

        Need(Dimension dimension, String question, Pattern evidence, String guidance) {
            this.dimension = dimension;
            this.question = Pattern.compile(question);
            this.evidence = evidence;
            this.guidance = guidance;
        }

        private boolean applies(String text) {
            return question.matcher(text).find();
        }

        boolean supported(String quote) {
            return this != CALCULATION && this != RELATION && this != ACTUAL_REFUND
                    && evidence.matcher(quote).find() && OPERATIVE.matcher(quote).find();
        }

        /** 关键词命中可用于编排。填补缺口还须说明业务对象、处置或回执，且不能借邻近系统的结论。 */
        private boolean scopedSupport(String text, String quote) {
            if (!supported(quote) || !BUSINESS_SCOPE.matcher(quote).find()) return false;
            var systems = NAMED_SYSTEM.matcher(text).results().map(java.util.regex.MatchResult::group).toList();
            if (!systems.isEmpty() && systems.stream().noneMatch(quote::contains)) return false;
            return switch (this) {
                case REJECTION, PARTIAL_REJECTION, TIMEOUT, FAILURE, DUPLICATE, RECOVERY -> FOLLOW_UP.matcher(quote).find();
                default -> true;
            };
        }
    }

    /** 逐项核对题面索取的字段。单条规则触及某字段并不能替代其余记录字段。 */
    private enum ExecutionField {
        ORDER("订单|单号"), OPERATION("工序|作业编号"), VERSION("版本"), STATUS("状态"),
        START("实际开始|开工时间|开始时间"), END("实际结束|完工时间|结束时间"), QUANTITY("数量|产量");

        private final Pattern label;

        ExecutionField(String label) { this.label = Pattern.compile(label); }

        private boolean present(String text) { return label.matcher(text).find(); }

        private static EnumSet<ExecutionField> requestedIn(String question) {
            var fields = EnumSet.noneOf(ExecutionField.class);
            for (var field : values()) if (field.present(question)) fields.add(field);
            return fields;
        }
    }

    private record Support(int index, JsonNode node) {
        private String quote() { return node.path("quote").asText(); }
        private String exact() {
            return LocalBusinessAnswer.exact(node.path("reference"));
        }
        private boolean example() {
            return exact().startsWith("case.") || exact().startsWith("scn.") || EXAMPLE_PASSAGE.matcher(quote()).find();
        }
        private int start() { return node.path("sourceLocation").path("startCodePoint").asInt(-1); }
        private int end() { return node.path("sourceLocation").path("endCodePoint").asInt(-1); }

        private Dimension dimension(String question) {
            return switch (node.path("kind").asText()) {
                case "CONDITION" -> Dimension.APPLICABILITY;
                case "EXCEPTION" -> Dimension.EXCEPTION;
                case "VERIFICATION" -> Need.RECEIPT.applies(question) ? Dimension.HANDOFF : Dimension.PROCEDURE;
                case "ACTION" -> Dimension.PROCEDURE;
                default -> Dimension.CONCLUSION;
            };
        }
    }

    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    record Section(Dimension dimension, Kind kind, String text, List<Integer> pointIndexes, List<String> relationshipRefs, String tool) {
        private static Section facts(Dimension dimension, List<Support> supports) {
            return new Section(dimension, Kind.FACT, dimension.introduction, supports.stream().map(Support::index).toList(), List.of(), null);
        }

        private static Section unknown(Dimension dimension, String guidance) {
            return new Section(dimension, Kind.UNKNOWN, guidance, List.of(), List.of(), null);
        }
    }

    record Summary(String version, Status status, List<Section> sections) {}
}
