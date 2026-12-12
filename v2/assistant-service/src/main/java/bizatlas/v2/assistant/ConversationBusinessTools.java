package bizatlas.v2.assistant;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.http.HttpClient;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

import bizatlas.contract.error.ValidationException;
import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.security.oauth2.jwt.Jwt;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** 把本地规划、公式和试算回执拼入对话证据，私有项目和计算参数只在本地使用。 */
public final class ConversationBusinessTools {
    private static final Pattern PROJECT = Pattern.compile("(?<![a-f0-9-])([a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12})(?![a-f0-9-])");
    private static final Pattern REVISION = Pattern.compile("(?:修订|revision)\\s*[：:#]?\\s*([1-9][0-9]{0,9})(?![0-9])", Pattern.CASE_INSENSITIVE);
    private static final Pattern QUOTED_FORMULA = Pattern.compile("(?:公式|formula)\\s*[：:]?\\s*(?:([a-z0-9.-]+@[0-9]+)\\s+)?(?:“([^”]+)”|\"([^\"]+)\")", Pattern.CASE_INSENSITIVE);
    private static final Pattern FACT = Pattern.compile("(?<![a-zA-Z0-9_.-])([a-zA-Z][a-zA-Z0-9_]{0,47})\\s*=\\s*(-?[0-9]{1,13}(?:\\.[0-9]{1,8})?)(?![a-zA-Z0-9_.%％]|[,，][0-9])");
    private static final String APS_LOAD_LABEL = "排程负荷率";
    private static final String APS_LOAD_KEY = "metric.manufacturing.aps-scheduling";
    private static final long APS_LOAD_VERSION = 1;
    // 显式排程赋值只允许分隔符连接，防止把备选数量或截断的小数当成零容量。
    private static final Pattern APS_SEPARATOR = Pattern.compile("[\\s,，、;；:：]*");
    private static final Pattern APS_END = Pattern.compile("\\s*[。?？]?\\s*");
    private static final String DURATION = "\\s*(?:为|是)?\\s*[:=]?\\s*([0-9]{1,12}(?:\\.[0-9]{1,6})?)\\s*分钟";
    private static final String SAME = "(?:同一|相同)";
    private static final String JOIN_SCOPE = "\\s*(?:[、,]|和|与|及)\\s*(?:" + SAME + ")?";
    private static final Pattern APS_COMMON_SCOPE = Pattern.compile("^" + SAME + "资源" + JOIN_SCOPE + "班次"
            + JOIN_SCOPE + "排程版本\\s*[:,，]\\s*");
    private static final Pattern BETWEEN_OPERANDS = Pattern.compile("\\s*[,，、;；]\\s*");
    private static final Pattern APS_SCOPE_CONFLICT = Pattern.compile(
            "不同|不相同|非(?:同一|相同)|不(?:是|属于|在|共用|共享)同一|另一|各自|跨(?:班次|资源|排程版本|版本)");
    private static final Pattern MINUTE_VALUE = Pattern.compile("[0-9]\\s*分钟");
    private static final Pattern PLANNED_MINUTES = Pattern.compile("(?<!未)已排(?:程)?(?:时长)?" + DURATION);
    private static final Pattern AVAILABLE_MINUTES = Pattern.compile("(?:有效班次|可用班次|有效产能|可用产能)(?:时长)?" + DURATION);
    /** Planning 的明确选型编码。待确认或旧版未知编码仍留在原修订，不被标为明确决定。 */
    private static final Set<String> RECORDED_DECISIONS = Set.of("REQUIRED", "RECOMMENDED", "OPTIONAL");
    private static final ObjectMapper JSON = new ObjectMapper();

    private ConversationBusinessTools() {}

    static boolean usesLocalInputs(String question) {
        return PROJECT.matcher(question).find() || QUOTED_FORMULA.matcher(question).find() || FACT.matcher(question).find()
                || asksForApsCalculation(question) || ScenarioTrial.localOnly(question);
    }

    static Result read(long sequence, String question, List<String> scopes, String token, HttpClient client)
            throws InterruptedException, ReferenceAnswer.EvidenceUnavailable {
        Project plan = PROJECT.matcher(question).find() ? project(sequence, projectInput(question), scopes, token, client) : null;
        Formula calculation = QUOTED_FORMULA.matcher(question).find() || asksForApsCalculation(question)
                ? formula(sequence, formulaInput(question), scopes, token) : null;
        return plan == null && calculation == null ? null : new Result(plan, calculation, null);
    }

    /** 只有唯一的项目与修订号可以转成工具输入，避免从并列选项中猜测。 */
    static ProjectInput projectInput(String question) {
        var project = PROJECT.matcher(question);
        var revision = REVISION.matcher(question);
        if (!project.find() || !revision.find()) return null;
        String key = project.group(1);
        long number = Long.parseLong(revision.group(1));
        return number > Integer.MAX_VALUE || project.find() || revision.find() ? null : new ProjectInput(key, number);
    }

    /** 从原始问题保留精确公式和数值，重复字段或不明确的引用都需要用户补充。 */
    static FormulaInput formulaInput(String question) {
        var formula = QUOTED_FORMULA.matcher(question);
        if (!formula.find()) return apsLoadInput(question);
        String reference = formula.group(1);
        String label = formula.group(2) == null ? formula.group(3) : formula.group(2);
        int cursor = formula.end();
        var exact = ConversationGraph.exactReferences(question);
        if (reference == null && exact.size() == 1) reference = exact.getFirst();
        if (formula.find() || reference == null || !exact.contains(reference)) return null;
        boolean aps = APS_LOAD_LABEL.equals(label) && reference.equals(APS_LOAD_KEY + "@" + APS_LOAD_VERSION);
        var facts = JSON.createObjectNode();
        var values = FACT.matcher(question);
        while (values.find()) {
            String key = values.group(1);
            if (facts.has(key)) return null;
            if (aps && (values.start() < cursor || !APS_SEPARATOR.matcher(question).region(cursor, values.start()).matches()
                    || !key.equals("planned") && !key.equals("available"))) return null;
            cursor = values.end();
            facts.put(key, new BigDecimal(values.group(2)));
        }
        if (aps && (facts.size() != 2 || !APS_END.matcher(question).region(cursor, question.length()).matches())) return null;
        String[] key = reference.split("@", 2);
        return new FormulaInput(key[0], Long.parseLong(key[1]), label, facts);
    }

    /** 两个分钟值须明确属于同一资源、班次和排程版本。公式及其单位由当前发行权威读取。 */
    static FormulaInput apsLoadInput(String question) {
        if (!asksForApsCalculation(question) || TrialNumbers.ambiguous(question)
                || !ConversationGraph.exactReferences(question).isEmpty()) return null;
        String normalized = Normalizer.normalize(question, Normalizer.Form.NFKC);
        var commonScope = APS_COMMON_SCOPE.matcher(normalized);
        if (!commonScope.find()) return null;
        var planned = PLANNED_MINUTES.matcher(normalized);
        var available = AVAILABLE_MINUTES.matcher(normalized);
        if (!planned.find() || !available.find() || MINUTE_VALUE.matcher(normalized).results().count() != 2) return null;
        boolean plannedFirst = planned.start() < available.start();
        var first = plannedFirst ? planned : available;
        var second = plannedFirst ? available : planned;
        if (first.start() != commonScope.end()
                || !BETWEEN_OPERANDS.matcher(normalized).region(first.end(), second.start()).matches()
                || APS_SCOPE_CONFLICT.matcher(normalized).region(second.end(), normalized.length()).find()) return null;
        var facts = JSON.createObjectNode();
        facts.put("planned", new BigDecimal(planned.group(1)));
        facts.put("available", new BigDecimal(available.group(1)));
        if (planned.find() || available.find()) return null;
        return new FormulaInput(APS_LOAD_KEY, APS_LOAD_VERSION, APS_LOAD_LABEL, facts);
    }

    private static boolean asksForApsCalculation(String question) {
        return question.contains(APS_LOAD_LABEL) && TrialNumbers.containsMinutes(question);
    }

    /** 读取精确项目修订时沿用当前调用者及 Planning 默认空间，调用方只获得用途受控的本地回执。 */
    static Project project(long sequence, ProjectInput input, List<String> scopes, String token, HttpClient client)
            throws InterruptedException, ReferenceAnswer.EvidenceUnavailable {
        if (!AssistantReadTools.ReadTool.PROJECT.authorized(scopes)) return failedProject(Status.NOT_AUTHORIZED);
        if (input == null) return failedProject(Status.NEEDS_INPUT);
        try {
            return readProject(sequence, input.key(), input.revision(), token, client);
        } catch (ReferenceAnswer.EvidenceUnavailable denied) {
            return failedProject(omission(denied.status));
        } catch (IOException | JacksonException unavailable) {
            return failedProject(Status.UNAVAILABLE);
        }
    }

    private static Project readProject(long sequence, String key, long number, String token, HttpClient client)
            throws IOException, InterruptedException {
        var data = AssistantReadTools.project(sequence, key, number, token, client);
        var context = data.path("context");
        var systems = context.path("systems");
        var choices = systems.valueStream()
                .map(system -> new ProjectChoice(system.path("topic").asText(""), system.path("module").asText(""),
                        system.path("decision").asText("")))
                .filter(choice -> !choice.topic().isBlank() && !choice.module().isBlank()
                        && RECORDED_DECISIONS.contains(choice.decision()))
                .toList();
        return new Project(Status.VERIFIED, key, number, data.path("title").stringValue(null),
                context.path("goal").stringValue(null), systems.size(), context.path("background").stringValue(null), choices);
    }

    private static Formula formula(long sequence, FormulaInput input, List<String> scopes, String token)
            throws InterruptedException, ReferenceAnswer.EvidenceUnavailable {
        if (!AssistantReadTools.ReadTool.FORMULA.authorized(scopes)) return new Formula(Status.NOT_AUTHORIZED, null, null);
        if (input == null) return new Formula(Status.NEEDS_INPUT, null, null);
        try {
            var receipt = ReferenceFormula.compute(Long.toString(sequence), input.knowledgeId(),
                    Long.toString(input.version()), input.label(), input.facts(), token);
            receipt = withCapacityReview(receipt);
            var value = receipt.calculation().value();
            return new Formula(Status.VERIFIED, receipt, value == null ? null : value.toPlainString());
        } catch (ReferenceFormula.FormulaUnavailable denied) {
            return new Formula(omission(denied.status), null, null);
        } catch (ValidationException invalid) {
            return new Formula(Status.NEEDS_INPUT, null, null);
        } catch (IOException unavailable) {
            return new Formula(Status.UNAVAILABLE, null, null);
        }
    }

    /** 只为已授权的精确排程指标补充复核建议，保留原条件，不推断现场停机或改排已经发生。 */
    static ReferenceFormula.Receipt withCapacityReview(ReferenceFormula.Receipt receipt) {
        var calculation = receipt.calculation();
        var reference = receipt.reference();
        if (calculation.status() != ReferenceFormula.Status.ZERO_DENOMINATOR
                || !APS_LOAD_LABEL.equals(receipt.label())
                || !APS_LOAD_KEY.equals(reference.path("knowledgeId").asText(""))
                || reference.path("version").asLong() != APS_LOAD_VERSION) return receipt;

        var conditions = new ArrayList<>(calculation.conditionsToConfirm());
        conditions.add("复核建议：有效班次容量为零，无法计算负荷率。请核对同一资源、班次和排程版本的有效分钟与已排工序占用，确认容量恢复为正后再试算。");
        var reviewed = new ReferenceFormula.Result(calculation.status(), calculation.value(), calculation.expression(),
                calculation.unit(), List.copyOf(conditions), calculation.affectedFields());
        return new ReferenceFormula.Receipt(reference, receipt.label(), reviewed);
    }

    private static Status omission(int status) throws ReferenceAnswer.EvidenceUnavailable {
        if (status == 401 || status == 403) throw new ReferenceAnswer.EvidenceUnavailable(status);
        return Status.UNAVAILABLE;
    }

    private static Project failedProject(Status status) {
        return new Project(status, null, null, null, null, null, null, null);
    }

    static Project chooseProject(List<ConversationProjectMemory.Option> options) {
        return new Project(Status.NEEDS_INPUT, null, null, null, null, null, null, null, options);
    }

    /** 规划和公式按各自的权威入口复验，保留仍可披露的其他独立证据。 */
    public static JsonNode replay(JsonNode answer, Jwt caller, HttpClient client) throws InterruptedException {
        return replay(answer, caller, client, null);
    }

    /** 历史试算只随已通过原文适用性校验的回合披露，缺少原问题、授权或计算依据时移除。 */
    public static JsonNode replay(JsonNode answer, Jwt caller, HttpClient client, String question) throws InterruptedException {
        String token = caller.getTokenValue();
        var tools = answer.path("businessTools");
        var project = tools.path("project");
        var formula = tools.path("formula");
        var trial = tools.path("refundTrial");
        var scopes = AssistantReadTools.scopes(caller);
        boolean hideProject = verified(project) && (!AssistantReadTools.ReadTool.PROJECT.authorized(scopes)
                || !projectVisible(answer.path("sequence").asLong(), project, token, client));
        // 权威接口的知识读取许可不能代替助手的复算用途许可，两项许可都要用本次身份验证。
        var options = project.path("options");
        List<ConversationProjectMemory.Option> currentOptions = !options.isArray() || options.isEmpty()
                || !AssistantReadTools.ReadTool.PROJECT.authorized(scopes) ? List.of()
                : ConversationProjectMemory.visibleOptions(answer.path("sequence").asLong(), options, token, client);
        boolean restrictOptions = options.isArray() && currentOptions.size() != options.size();
        boolean hideFormula = verified(formula) && (!AssistantReadTools.ReadTool.FORMULA.authorized(scopes)
                || !formulaVisible(answer.path("sequence").asText(""), formula, token, client));
        boolean hideTrial = (trial.has("reference") || !trial.path("amounts").isEmpty()) && !trialVisible(answer, trial, caller);
        boolean hideScenario = tools.has("scenarioTrial") && !scenarioVisible(answer, question, scopes);
        if (!hideProject && !hideFormula && !hideTrial && !hideScenario && !restrictOptions) return answer;
        var restricted = (ObjectNode) answer.deepCopy();
        var visibleTools = (ObjectNode) restricted.path("businessTools");
        if (hideScenario) visibleTools.remove("scenarioTrial");
        if (hideProject) visibleTools.set("project", JSON.valueToTree(failedProject(Status.UNAVAILABLE)));
        if (restrictOptions) visibleTools.set("project", JSON.valueToTree(chooseProject(currentOptions)));
        if (hideFormula) visibleTools.set("formula", JSON.valueToTree(new Formula(Status.UNAVAILABLE, null, null)));
        if (hideTrial) {
            visibleTools.set("refundTrial", JSON.valueToTree(CouponRefundTrial.unavailable(CouponRefundTrial.Status.UNAVAILABLE)));
            if (ReferenceAnswer.Status.REFERENCES.name().equals(answer.path("status").asText(""))) {
                restricted.put("status", ReferenceAnswer.Status.RETRIEVAL_ONLY.name());
            }
        }
        return restricted;
    }

    private static boolean scenarioVisible(JsonNode answer, String question, List<String> scopes) {
        var derived = ScenarioTrial.derive(question, scopes, answer.path("points"));
        return derived != null && derived.reference().path("sequence").asLong(-1) == answer.path("sequence").asLong()
                && answer.path("evidence").valueStream().anyMatch(row -> derived.reference().equals(row.path("reference")))
                && answer.path("businessTools").path("scenarioTrial").equals(JSON.valueToTree(derived));
    }

    /** 会话权威先核对引用及来源，金额回放仍要求当前计算用途和该回合引用同一精确版本。 */
    private static boolean trialVisible(JsonNode answer, JsonNode trial, Jwt caller) {
        if (!CouponRefundTrial.authorized(AssistantReadTools.scopes(caller))) return false;
        var reference = trial.path("reference");
        String key = reference.path("knowledgeId").asText("") + "@" + reference.path("version").asText("");
        return CouponRefundTrial.REFERENCE.equals(key)
                && answer.path("sequence").asText("").equals(reference.path("sequence").asText(""))
                && answer.path("evidence").valueStream().anyMatch(source -> reference.equals(source.path("reference")));
    }

    /** 回放时只有仍然可读的项目回执才能承载由其驱动的证据。 */
    public static boolean hasVerifiedProject(JsonNode answer) {
        return verified(answer.path("businessTools").path("project"));
    }

    /** 项目选项也需在最终身份复核后再次校验，避免在回放中透露已撤权的项目标题。 */
    public static boolean hasProjectOptions(JsonNode answer) {
        return answer != null && !answer.path("businessTools").path("project").path("options").isEmpty();
    }

    private static boolean verified(JsonNode tool) {
        return Status.VERIFIED.name().equals(tool.path("status").asText(""));
    }

    private static boolean projectVisible(long sequence, JsonNode project, String token, HttpClient client)
            throws InterruptedException {
        String key = project.path("key").asText("");
        long revision = project.path("revision").asLong();
        try {
            if (PROJECT.matcher(key).matches() && revision > 0 && revision <= Integer.MAX_VALUE) {
                var current = readProject(sequence, key, revision, token, client);
                // JSON 落库回读可能将小整数解成不同节点类型，比较实际业务值。
                return Objects.equals(current.title(), project.path("title").stringValue(null))
                        && Objects.equals(current.goal(), project.path("goal").stringValue(null))
                        && current.systemCount() == project.path("systemCount").asInt(-1)
                        // 旧历史不含新增字段，只按原字段复核。新历史要验证实际保存的背景及选型。
                        && (!project.has("background") || Objects.equals(current.background(), project.path("background").stringValue(null)))
                        && (!project.has("choices") || JSON.valueToTree(current.choices()).equals(project.path("choices")));
            }
        } catch (IOException | JacksonException unavailable) {
            return false;
        }
        return false;
    }

    private static boolean formulaVisible(String sequence, JsonNode formula, String token, HttpClient client)
            throws InterruptedException {
        var receipt = formula.path("receipt");
        var reference = receipt.path("reference");
        if (!sequence.equals(reference.path("sequence").asText(""))) return false;
        try {
            return ReferenceFormula.stillVisible(sequence, reference.path("knowledgeId").asText(""),
                    reference.path("version").asText(""), receipt.path("label").asText(""), token, client);
        } catch (IOException unavailable) {
            return false;
        }
    }

    record ProjectInput(String key, long revision) {}
    record FormulaInput(String knowledgeId, long version, String label, ObjectNode facts) {
        String exact() { return knowledgeId + "@" + version; }
    }
    enum Status { VERIFIED, NEEDS_INPUT, NOT_AUTHORIZED, UNAVAILABLE }
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Result(Project project, Formula formula, CouponRefundTrial.Trial refundTrial, ScenarioTrial scenarioTrial) {
        Result(Project project, Formula formula, CouponRefundTrial.Trial refundTrial) {
            this(project, formula, refundTrial, null);
        }
    }
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Project(Status status, String key, Long revision, String title, String goal, Integer systemCount,
                   String background, List<ProjectChoice> choices, List<ConversationProjectMemory.Option> options) {
        Project(Status status, String key, Long revision, String title, String goal, Integer systemCount,
                String background, List<ProjectChoice> choices) {
            this(status, key, revision, title, goal, systemCount, background, choices, null);
        }
    }
    /** 精确修订中明确记录的选型，包括必选、推荐和可选三种不同含义。 */
    record ProjectChoice(String topic, String module, String decision) {}
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Formula(Status status, ReferenceFormula.Receipt receipt, String exactValue) {}
}
