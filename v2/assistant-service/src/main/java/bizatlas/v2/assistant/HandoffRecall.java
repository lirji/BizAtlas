package bizatlas.v2.assistant;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import bizatlas.contract.error.InfrastructureException;

/** 将跨系统排程问句的触发原因与下发、接收和回执取证分开，保持当前发行及调用者权限。 */
final class HandoffRecall {
    private static final Pattern SCHEDULING = Pattern.compile("排程|改排|工序派工|派工版本");
    private static final Pattern DISPATCH = Pattern.compile("下发|发布|接收|回传|回执|派工");
    private static final String DISPATCH_TERMS = "下发 回传 回执 计划版本 工序 原版本 接收 范围 派工 反馈 拒绝";
    private static final String RECEIPT_TERMS = "工序回执 原版本 接收 范围 反馈";
    private static final String ANSWER_TERMS = "计划版本 工序范围 执行状态 实际执行 已开工 逐行 逐工序 接受范围 拒绝 原键 回执";
    private static final String RULE = "rule.";
    private static final String FUNCTION = "fn.";
    private static final String TECHNIQUE = "tech.";
    private static final String SCENARIO = "scn.";

    private HandoffRecall() {}

    /** 只提升同一业务键下的规则和操作。单独命中的泛流程仍沿原问题的候选顺序。 */
    static List<String> focused(String question, List<String> original, SearchReader reader) throws InterruptedException, IOException {
        var systems = ConversationGraph.systems(question);
        if (original.isEmpty() || !schedulingHandoff(question, systems)) {
            return List.of();
        }
        String subjects = String.join(" ", systems);
        var dispatch = optionalSearch(reader, subjects + " " + DISPATCH_TERMS);
        var pair = pair(dispatch, original);
        if (pair.isEmpty()) return List.of();
        String work = key(pair.getFirst());
        var focused = new ArrayList<>(pair);
        optionalSearch(reader, subjects + " " + RECEIPT_TERMS).stream()
                .filter(ref -> ref.startsWith(TECHNIQUE) && related(work, key(ref))).findFirst().ifPresent(focused::add);
        dispatch.stream().filter(ref -> ref.startsWith(SCENARIO) && key(ref).equals(work)).findFirst().ifPresent(focused::add);
        return List.copyOf(focused);
    }

    /** 答点优先级只由本次精确读取的规则与操作确定。缺少任一来源时沿原来的选句。 */
    static String answerWork(String question, List<String> references) {
        if (!schedulingHandoff(question, ConversationGraph.systems(question))) return "";
        var pair = pair(references, references);
        return pair.isEmpty() ? "" : key(pair.getFirst());
    }

    static String answerTerms(String question, String work, String source) {
        return related(work, key(source)) ? question + " " + ANSWER_TERMS : question;
    }

    static boolean sameWork(String work, String source) {
        return work.equals(key(source));
    }

    static List<String> first(List<String> focused, List<String> original, int limit) {
        return Stream.concat(focused.stream(), original.stream()).distinct().limit(limit).toList();
    }

    /** 词法增强暂不可用时仍使用已取得的原问题候选。权限拒绝和回执异常由调用方处理。 */
    private static List<String> optionalSearch(SearchReader reader, String query) throws IOException, InterruptedException {
        try {
            return reader.read(query);
        } catch (ReferenceAnswer.EvidenceUnavailable unavailable) {
            if (unavailable.status < 500) throw unavailable;
            return List.of();
        } catch (InfrastructureException invalidReceipt) {
            throw invalidReceipt;
        } catch (IOException unavailable) {
            return List.of();
        }
    }

    /** 这套词表描述计划发布至执行回执。资源日历和其他交接继续使用各自原问题。 */
    private static boolean schedulingHandoff(String question, List<String> systems) {
        return systems.size() == 2 && systems.contains("APS") && systems.contains("MES")
                && SCHEDULING.matcher(question).find() && DISPATCH.matcher(question).find();
    }

    private static List<String> pair(List<String> references, List<String> original) {
        for (String rule : references) {
            if (!rule.startsWith(RULE)) continue;
            String work = key(rule);
            if (original.stream().noneMatch(ref -> related(work, key(ref)))) continue;
            var function = references.stream().filter(ref -> ref.startsWith(FUNCTION) && key(ref).equals(work)).findFirst();
            if (function.isPresent()) return List.of(rule, function.get());
        }
        return List.of();
    }

    /** 比较已返回的语义键，避免凭主题、类型或版本构造未经 Search 和 Authority 核验的引用。 */
    private static boolean related(String work, String method) {
        int leaf = work.lastIndexOf('.');
        if (work.equals(method)) return true;
        if (leaf < 0) return false;
        String parent = work.substring(0, leaf);
        return parent.equals(method) || method.startsWith(parent + ".");
    }

    private static String key(String reference) {
        return reference.substring(reference.indexOf('.') + 1, reference.lastIndexOf('@'));
    }

    @FunctionalInterface
    interface SearchReader {
        List<String> read(String query) throws IOException, InterruptedException;
    }
}
