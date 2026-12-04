package bizatlas.v2.assistant;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.http.HttpClient;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

import bizatlas.contract.error.ValidationException;
import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.security.oauth2.jwt.Jwt;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** 把用户明确提供的规划修订和公式输入拼入对话证据，私有项目和计算参数只在本地使用。 */
public final class ConversationBusinessTools {
    private static final Pattern PROJECT = Pattern.compile("(?<![a-f0-9-])([a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12})(?![a-f0-9-])");
    private static final Pattern REVISION = Pattern.compile("(?:修订|revision)\\s*[：:#]?\\s*([1-9][0-9]{0,9})(?![0-9])", Pattern.CASE_INSENSITIVE);
    private static final Pattern QUOTED_FORMULA = Pattern.compile("(?:公式|formula)\\s*[：:]?\\s*(?:([a-z0-9.-]+@[0-9]+)\\s+)?(?:“([^”]+)”|\"([^\"]+)\")", Pattern.CASE_INSENSITIVE);
    private static final Pattern FACT = Pattern.compile("(?<![a-zA-Z0-9_.-])([a-zA-Z][a-zA-Z0-9_]{0,47})\\s*=\\s*(-?[0-9]{1,13}(?:\\.[0-9]{1,8})?)(?![a-zA-Z0-9_.%％]|[,，][0-9])");
    private static final ObjectMapper JSON = new ObjectMapper();

    private ConversationBusinessTools() {}

    static boolean usesLocalInputs(String question) {
        return PROJECT.matcher(question).find() || QUOTED_FORMULA.matcher(question).find() || FACT.matcher(question).find();
    }

    static Result read(long sequence, String question, List<String> scopes, String token, HttpClient client)
            throws InterruptedException, ReferenceAnswer.EvidenceUnavailable {
        var project = PROJECT.matcher(question);
        var label = QUOTED_FORMULA.matcher(question);
        Project plan = null;
        if (project.find()) {
            String key = project.group(1);
            plan = project.find() ? failedProject(Status.NEEDS_INPUT) : project(sequence, question, scopes, token, client, key);
        }
        Formula formula = null;
        if (label.find()) {
            String reference = label.group(1);
            String name = label.group(2) == null ? label.group(3) : label.group(2);
            formula = label.find() ? new Formula(Status.NEEDS_INPUT, null, null)
                    : formula(sequence, question, scopes, token, reference, name);
        }
        return plan == null && formula == null ? null : new Result(plan, formula);
    }

    private static Project project(long sequence, String question, List<String> scopes, String token, HttpClient client, String key)
            throws InterruptedException, ReferenceAnswer.EvidenceUnavailable {
        if (!AssistantReadTools.ReadTool.PROJECT.authorized(scopes)) return failedProject(Status.NOT_AUTHORIZED);
        var revision = REVISION.matcher(question);
        if (!revision.find()) return failedProject(Status.NEEDS_INPUT);
        long number = Long.parseLong(revision.group(1));
        if (number > Integer.MAX_VALUE || revision.find()) return failedProject(Status.NEEDS_INPUT);
        try {
            return readProject(sequence, key, number, token, client);
        } catch (ReferenceAnswer.EvidenceUnavailable denied) {
            return failedProject(omission(denied.status));
        } catch (IOException unavailable) {
            return failedProject(Status.UNAVAILABLE);
        }
    }

    private static Project readProject(long sequence, String key, long number, String token, HttpClient client)
            throws IOException, InterruptedException {
        var data = AssistantReadTools.project(sequence, key, number, token, client);
        var context = data.path("context");
        return new Project(Status.VERIFIED, key, number, data.path("title").stringValue(null),
                context.path("goal").stringValue(null), context.path("systems").size());
    }

    private static Formula formula(long sequence, String question, List<String> scopes, String token, String reference, String label)
            throws InterruptedException, ReferenceAnswer.EvidenceUnavailable {
        if (!AssistantReadTools.ReadTool.FORMULA.authorized(scopes)) return new Formula(Status.NOT_AUTHORIZED, null, null);
        var exact = ConversationGraph.exactReferences(question);
        if (reference == null && exact.size() == 1) reference = exact.getFirst();
        if (reference == null || !exact.contains(reference)) return new Formula(Status.NEEDS_INPUT, null, null);
        var facts = JSON.createObjectNode();
        var values = FACT.matcher(question);
        while (values.find()) {
            String key = values.group(1);
            if (facts.has(key)) return new Formula(Status.NEEDS_INPUT, null, null);
            facts.put(key, new BigDecimal(values.group(2)));
        }
        String[] key = reference.split("@", 2);
        try {
            var receipt = ReferenceFormula.compute(Long.toString(sequence), key[0], key[1], label, facts, token);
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

    private static Status omission(int status) throws ReferenceAnswer.EvidenceUnavailable {
        if (status == 401 || status == 403) throw new ReferenceAnswer.EvidenceUnavailable(status);
        return Status.UNAVAILABLE;
    }

    private static Project failedProject(Status status) {
        return new Project(status, null, null, null, null, null);
    }

    /** 规划和公式按各自的权威入口复验，保留仍可披露的其他独立证据。 */
    public static JsonNode replay(JsonNode answer, Jwt caller, HttpClient client) throws InterruptedException {
        String token = caller.getTokenValue();
        var tools = answer.path("businessTools");
        var project = tools.path("project");
        var formula = tools.path("formula");
        boolean hideProject = verified(project) && !projectVisible(answer.path("sequence").asLong(), project, token, client);
        // 权威接口的知识读取许可不能代替助手的复算用途许可，两项许可都要用本次身份验证。
        boolean hideFormula = verified(formula) && (!AssistantReadTools.ReadTool.FORMULA.authorized(AssistantReadTools.scopes(caller))
                || !formulaVisible(answer.path("sequence").asText(""), formula, token, client));
        if (!hideProject && !hideFormula) return answer;
        var restricted = (ObjectNode) answer.deepCopy();
        var visibleTools = (ObjectNode) restricted.path("businessTools");
        if (hideProject) visibleTools.set("project", JSON.valueToTree(failedProject(Status.UNAVAILABLE)));
        if (hideFormula) visibleTools.set("formula", JSON.valueToTree(new Formula(Status.UNAVAILABLE, null, null)));
        return restricted;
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
                        && current.systemCount() == project.path("systemCount").asInt(-1);
            }
        } catch (IOException unavailable) {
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

    enum Status { VERIFIED, NEEDS_INPUT, NOT_AUTHORIZED, UNAVAILABLE }
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Result(Project project, Formula formula) {}
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Project(Status status, String key, Long revision, String title, String goal, Integer systemCount) {}
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Formula(Status status, ReferenceFormula.Receipt receipt, String exactValue) {}
}
