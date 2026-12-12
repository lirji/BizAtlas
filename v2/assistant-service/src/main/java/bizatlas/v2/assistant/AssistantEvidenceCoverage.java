package bizatlas.v2.assistant;

import java.io.IOException;
import java.text.Normalizer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

import bizatlas.contract.error.InfrastructureException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;

/** 本机复合问题的补证计划。词法命中仅用于调配取证预算，不能确认业务事实或适用性。 */
final class AssistantEvidenceCoverage {
    static final String ENABLED = "BIZATLAS_V2_ASSISTANT_EVIDENCE_COVERAGE_ENABLED";
    static final int INITIAL_CANDIDATES = 8;
    private static final int FOCUSED_CANDIDATES = 4;
    private static final int SUPPLEMENTARY_READS = 4;
    private static final int MIN_QUESTION_LENGTH = 18;
    private static final Duration SUPPLEMENTARY_BUDGET = Duration.ofMillis(2500);
    private static final Duration FOCUSED_BUDGET = Duration.ofSeconds(1);
    private static final Logger LOG = LoggerFactory.getLogger(AssistantEvidenceCoverage.class);
    private static final Pattern CLAUSES = Pattern.compile("[，,。；;？！!?：:\\n]+|以及|另外|同时|并且");
    private static final Pattern QUESTION_WORDS = Pattern.compile(
            "请问|请说明|想了解|分别|怎么|怎样|如何|什么|哪些?|是否|能否|应该|需要|是不是|可以|以及|请给出");
    private static final Pattern WORDS = Pattern.compile("[a-z][a-z0-9]+|\\p{IsHan}{2,}");

    private final String question;
    private final String subject;
    private final List<Need> needs;
    private final long start = System.nanoTime();

    private AssistantEvidenceCoverage(String question, String subject, List<Need> needs) {
        this.question = question;
        this.subject = subject;
        this.needs = needs;
    }

    /** 短词、单维度及精确版本的问法沿原路径。混合和附带不同条件的需求才动用候补。 */
    static AssistantEvidenceCoverage plan(String question) {
        if (question.length() < MIN_QUESTION_LENGTH || !ConversationGraph.exactReferences(question).isEmpty()) return null;
        String normalized = Normalizer.normalize(question, Normalizer.Form.NFKC);
        var clauses = CLAUSES.splitAsStream(normalized).map(String::strip).filter(part -> !part.isBlank()).toList();
        if (clauses.isEmpty()) return null;
        var needs = new ArrayList<Need>();
        for (var dimension : Dimension.values()) {
            for (String clause : clauses) {
                if (!dimension.request.matcher(clause).find()) continue;
                var topic = terms(dimension.request.matcher(clause).replaceAll(" "));
                if (topic.isEmpty() && needs.stream().anyMatch(known -> known.dimension() == dimension)) continue;
                var need = new Need(dimension, clause, topic);
                if (needs.stream().noneMatch(known -> known.dimension() == dimension && known.terms().equals(topic))) {
                    needs.add(need);
                }
            }
        }
        if (needs.size() < 2) return null;
        return new AssistantEvidenceCoverage(question, clauses.getFirst(), List.copyOf(needs));
    }

    /** 先检查原候选的合规原句。保留原问候选与缺口子查询各自的排序，在一次补查内择优读取。 */
    Supplement supplement(long release, List<String> candidates, List<String> initial, List<JsonNode> originals,
                          SearchReader search, EvidenceReader evidence) throws IOException, InterruptedException {
        var gaps = needs.stream().filter(need -> originals.stream().noneMatch(source -> supports(need, source))).toList();
        if (gaps.isEmpty()) {
            trace(release, candidates.size(), initial.size(), 0, 0, 0, 0, 0, 0, 0, "covered");
            return Supplement.empty();
        }
        long deadline = System.nanoTime() + SUPPLEMENTARY_BUDGET.toNanos();
        int searchCalls = 0;
        var focused = List.<String>of();
        String query = focusQuery(gaps);
        if (!query.isBlank()) {
            searchCalls++;
            try {
                focused = search.read(query, FOCUSED_CANDIDATES, FOCUSED_BUDGET);
            } catch (InfrastructureException invalidReceipt) {
                throw invalidReceipt;
            } catch (ReferenceAnswer.EvidenceUnavailable unavailable) {
                if (unavailable.status < 500) throw unavailable;
            } catch (IOException unavailable) {
                // 辅助查询超时或失联时还可读取同一原问已授权召回的候选。
            }
        }
        var pending = complement(candidates, initial, focused);
        long remaining = deadline - System.nanoTime();
        if (pending.isEmpty() || remaining <= 0) {
            trace(release, candidates.size(), initial.size(), searchCalls, focused.size(), 0, 0, 0,
                    gaps.size(), gaps.size(), remaining <= 0 ? "budget" : "no-candidates");
            return Supplement.empty();
        }
        try {
            var read = evidence.read(pending, Duration.ofNanos(remaining));
            var result = applicable(gaps, pending, read);
            var unresolved = gaps.stream().filter(need -> result.rows().stream().noneMatch(source -> supports(need, source))).toList();
            trace(release, candidates.size(), initial.size(), searchCalls, focused.size(), pending.size(), read.size(),
                    result.rows().size(), gaps.size(), unresolved.size(),
                    result.rows().isEmpty() ? "no-matching-passage" : "read");
            return result;
        } catch (InfrastructureException invalidReceipt) {
            throw invalidReceipt;
        } catch (ReferenceAnswer.EvidenceUnavailable unavailable) {
            // 权限变化和精确版本失效不能当作性能降级。
            if (unavailable.status < 500) throw unavailable;
        } catch (IOException unavailable) {
            // 补充读取尚未交付，原候选仍须完成披露前复验。
        }
        trace(release, candidates.size(), initial.size(), searchCalls, focused.size(), pending.size(), 0, 0,
                gaps.size(), gaps.size(), "unavailable");
        return Supplement.empty();
    }

    /** 不把同一精确卡安排到两批，也保留原问第 5 至 8 位发现同题资料的机会。 */
    static List<String> complement(List<String> ranked, List<String> initial, List<String> focused) {
        var reserve = ranked.stream().filter(ref -> !initial.contains(ref)).iterator();
        var gaps = focused.stream().filter(ref -> !initial.contains(ref)).iterator();
        var selected = new LinkedHashSet<String>();
        while (selected.size() < SUPPLEMENTARY_READS && (reserve.hasNext() || gaps.hasNext())) {
            if (reserve.hasNext()) selected.add(reserve.next());
            if (selected.size() < SUPPLEMENTARY_READS && gaps.hasNext()) selected.add(gaps.next());
        }
        return List.copyOf(selected);
    }

    /** 末位候选仍可能有唯一业务答点。补证进入展示前须保留首批已有原句。 */
    static List<JsonNode> forDisclosure(List<JsonNode> primary, Supplement verified, int limit,
                                        String question, String workflowReserve) {
        int promoted = Math.min(verified.rows().size(), Math.max(1, limit - primary.size()));
        var result = new ArrayList<JsonNode>(limit);
        result.addAll(primary.subList(0, Math.min(primary.size(), limit - promoted)));
        result.addAll(verified.rows().subList(0, promoted));
        if (result.containsAll(primary)) return List.copyOf(result);
        var covered = ReferenceBusinessAnswer.localQuestionPoints(result, question, false, false, workflowReserve);
        var existing = ReferenceBusinessAnswer.localQuestionPoints(primary, question, false, false, workflowReserve);
        return covered.containsAll(existing) ? List.copyOf(result) : primary;
    }

    private String focusQuery(List<Need> gaps) {
        String focus = gaps.getFirst().clause();
        // 单句问题仍保留原题主语。分句时将漏项置于前部，并带回首句的业务主题。
        String query = focus + " " + gaps.getFirst().dimension().query + (focus.equals(subject) ? "" : " " + subject);
        if (query.length() > ReferenceAnswer.MAX_QUERY_LENGTH) {
            int end = ReferenceAnswer.MAX_QUERY_LENGTH;
            query = query.substring(0, Character.isHighSurrogate(query.charAt(end - 1)) ? end - 1 : end).strip();
        }
        return query.equals(question) ? "" : query;
    }

    private Supplement applicable(List<Need> gaps, List<String> references, List<JsonNode> rows) {
        var refs = new ArrayList<String>();
        var selected = new ArrayList<JsonNode>();
        for (int index = 0; index < rows.size(); index++) {
            var source = rows.get(index);
            if (gaps.stream().noneMatch(need -> supports(need, source))) continue;
            refs.add(references.get(index));
            selected.add(source);
        }
        return new Supplement(List.copyOf(refs), List.copyOf(selected));
    }

    /** 必须在允许使用的完整原句中找到维度，且至少有两个题面词片段支撑主题。 */
    private boolean supports(Need need, JsonNode source) {
        var topic = need.terms().isEmpty() ? terms(subject) : need.terms();
        String title = source.path("title").asText();
        return ReferenceBusinessAnswer.applicablePassages(source, question).stream().anyMatch(passage ->
                need.dimension().evidence.matcher(passage.text()).find()
                        && terms(title + " " + passage.text()).stream().filter(topic::contains).limit(2).count() >= 2);
    }

    private static Set<String> terms(String text) {
        String normalized = Normalizer.normalize(text, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        var terms = new LinkedHashSet<String>();
        WORDS.matcher(QUESTION_WORDS.matcher(normalized).replaceAll(" ")).results().map(MatchResult::group).forEach(word -> {
            if (word.charAt(0) >= 'a' && word.charAt(0) <= 'z') {
                terms.add(word);
            } else {
                int[] codePoints = word.codePoints().toArray();
                for (int index = 0; index < codePoints.length - 1; index++) {
                    terms.add(new String(codePoints, index, 2));
                }
            }
        });
        return terms;
    }

    /** 只记数量、阶段和粗粒度维度，日志不携带问题、正文、引用键或调用者信息。 */
    private void trace(long release, int candidates, int initial, int searches, int focused, int attempted, int read,
                       int added, int gapsBefore, int gapsAfter, String outcome) {
        LOG.debug("assistant-evidence-coverage release={} searchCalls={} initialCandidates={} focusedCandidates={} "
                        + "exactReads={} readCards={} addedCards={} gapsBefore={} gapsAfter={} supplement={} elapsedMs={}",
                release, 1 + searches, candidates, focused, (initial == 0 ? 0 : 1) + (attempted == 0 ? 0 : 1),
                initial + read, added, gapsBefore, gapsAfter, outcome, Duration.ofNanos(System.nanoTime() - start).toMillis());
    }

    private enum Dimension {
        CONDITION("前置|准入|门槛|允许|生效|满足|情况下|能否|是否可以|适用|取决于|之前|才可以|要不要|可不可以|拦截",
                "仅|必须|需要|满足|先|未|已|不得|门槛|适用|达到|生效|批准|授权", "适用 前置 条件"),
        PROCESS("流程|步骤|顺序|操作|办理|处理|处置|上线|下发|演练|准备|恢复|保存|配置|接入|设计|排查|拆成",
                "先|再|后|提交|确认|处理|执行|复核|同步|登记|验收|推进|形成|返回|保留", "流程 操作 步骤"),
        EXCEPTION("异常|拒绝|失败|超时|未生效|不一致|错误|撤回|回滚|冲突|越权|有误|不能|禁止",
                "异常|拒绝|失败|超时|不一致|撤回|不得|不应|阻断|禁止|保护|保留|终止|回退|回滚|不可", "异常 例外 处置"),
        RECOVERY("重试|重复|补偿|恢复|回查|幂等|回滚|撤销|重新|追溯",
                "重试|重复|补偿|恢复|回查|幂等|回滚|回退|撤销|重开|原版本|原记录|重新|追溯", "恢复 幂等 原记录"),
        HANDOFF("接收|上游|下游|分工|责任|协作|交接|同步|回传|回执|对账|反馈|账实|凭证|证据",
                "负责|接收|校验|登记|核对|回写|回传|回执|反馈|对账|凭证|证据|发起|读取|记录", "责任 交接 回执"),
        AMOUNT("金额|扣减|分摊|计算|试算|口径|差额|余量|多少|余额|数量|时限",
                "金额|应付|应收|扣减|分摊|计算|口径|差额|余量|余额|数量|基数|比例|上限|时限", "口径 基数 上限");

        private final Pattern request;
        private final Pattern evidence;
        private final String query;

        Dimension(String request, String evidence, String query) {
            this.request = Pattern.compile(request);
            this.evidence = Pattern.compile(evidence);
            this.query = query;
        }
    }

    private record Need(Dimension dimension, String clause, Set<String> terms) {}

    record Supplement(List<String> references, List<JsonNode> rows) {
        static Supplement empty() {
            return new Supplement(List.of(), List.of());
        }
    }

    @FunctionalInterface
    interface SearchReader {
        List<String> read(String query, int limit, Duration timeout) throws IOException, InterruptedException;
    }

    @FunctionalInterface
    interface EvidenceReader {
        List<JsonNode> read(List<String> references, Duration timeout) throws IOException, InterruptedException;
    }
}
