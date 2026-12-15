package bizatlas.v2.assistant;

import java.io.ByteArrayInputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import bizatlas.contract.error.SystemException;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import reactor.core.publisher.Flux;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static bizatlas.v2.assistant.ReferenceAnswer.FallbackReason.EVIDENCE_EXCERPT_INCOMPLETE;
import static bizatlas.v2.assistant.ReferenceAnswer.FallbackReason.MODEL_BUDGET_EXHAUSTED;
import static bizatlas.v2.assistant.ReferenceAnswer.FallbackReason.MODEL_INVALID_OUTPUT;
import static bizatlas.v2.assistant.ReferenceAnswer.FallbackReason.MODEL_NOT_AVAILABLE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReferenceBusinessAnswerTest {
    private static final String PROMPT = ReferenceBusinessAnswer.PROMPT;
    private static final String INPUT_DIGEST = "9".repeat(64);
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void acceptsOnlyAnExactKnowledgeAnchorInAnswerRequests() throws Exception {
        var body = """
                {"question":"有哪些适用条件？","knowledgeReference":{"knowledgeId":"rule.example.approval","version":4294967295}}
                """;
        var input = ReferenceAnswer.readQuery(bytes(body), true);
        assertEquals("有哪些适用条件？", input.question());
        assertEquals("rule.example.approval@4294967295", input.knowledgeReference());
        assertThrows(IllegalArgumentException.class, () -> ReferenceAnswer.readQuery(bytes(body), false));
        for (String invalid : List.of(body.replace("4294967295", "4294967296"), body.replace("4294967295", "1.5"),
                body.replace("rule.example.approval", "bad rule.example.approval"),
                body.replace("4294967295", "1,\"excerpt\":\"untrusted\""))) {
            assertThrows(IllegalArgumentException.class, () -> ReferenceAnswer.readQuery(bytes(invalid), true), invalid);
        }
    }

    @Test
    void retainsLinkedRuleOnlyWhenTheSecondOccurrenceIsApplicable() {
        String anchor = "变更负责人前核对当前项目状态。";
        String continuation = "保留授权决定及依据供审计复查。";
        String lead = anchor + continuation;
        String prefix = lead + " 部门主管发起申请。 ";
        var row = focusedSource("rule.fixture.assignment", "项目交接", prefix + lead);
        String question = "变更项目负责人需要什么条件？";
        assertEquals(List.of(anchor), ReferenceBusinessAnswer.localQuestionPoints(List.of(row), question, false)
                .stream().map(ReferenceAnswer.AnswerPoint::text).toList());
        assertEquals(List.of(anchor, continuation), ReferenceBusinessAnswer.companionPoints(List.of(row), question)
                .stream().map(ReferenceAnswer.AnswerPoint::text).toList());
        row.putArray("answerPointExclusions").addObject().put("startCodePoint", prefix.length())
                .put("endCodePoint", prefix.length() + lead.length());
        assertEquals(List.of(anchor), ReferenceBusinessAnswer.companionPoints(List.of(row), question)
                .stream().map(ReferenceAnswer.AnswerPoint::text).toList());
    }

    @Test
    void localContextShowsOnlyBoundedCompleteAndApplicableSourceQuotes() {
        var anchor = source(1, "📦 审批回执缺失时必须暂停放行。示例：单笔10元。审批通过后，按申请版本核对付款授权。只取得一部分", true);
        var related = source(2, "风险登记属于独立文档。付款授权需要逐笔对照有效期及金额上限。", false);
        var unrelated = source(3, "出库托盘需要采集序列及尺寸。", false);
        var points = ReferenceBusinessAnswer.localQuestionPoints(List.of(anchor, related, unrelated),
                "审批回执和付款授权怎样核对？", true);
        assertEquals(List.of("📦 审批回执缺失时必须暂停放行。", "审批通过后，按申请版本核对付款授权。",
                "付款授权需要逐笔对照有效期及金额上限。"), points.stream().map(ReferenceAnswer.AnswerPoint::text).toList());
        for (var point : points) {
            var item = anchor.path("reference").equals(point.reference()) ? anchor : related;
            String excerpt = item.path("excerpt").asText();
            var offset = point.sourceLocation();
            assertEquals(INPUT_DIGEST, offset.inputSha256());
            assertEquals(point.quote(), excerpt.substring(excerpt.offsetByCodePoints(0, offset.startCodePoint()),
                    excerpt.offsetByCodePoints(0, offset.endCodePoint())));
        }
    }

    @Test
    void separatesAnUnpunctuatedRuleAndItsCounterexampleForLiveAndHistoricalPoints() {
        String rule = "📦 部分退款按原分摊核对预算";
        String wrong = "单凭参与扣预算，再重复释放同一笔退款。";
        var source = (tools.jackson.databind.node.ObjectNode) source(1, rule + " " + wrong, false);
        ((tools.jackson.databind.node.ObjectNode) source.path("reference")).put("knowledgeId", "rule.fixture.campaign");
        source.remove("answerPointExclusions");
        assertTrue(ReferenceBusinessAnswer.localPoints(source).isEmpty());

        source.putArray("answerPointExclusions").addObject()
                .put("startCodePoint", rule.codePointCount(0, rule.length()) + 1)
                .put("endCodePoint", source.path("excerpt").asText().codePointCount(0, source.path("excerpt").asText().length()));
        var points = ReferenceBusinessAnswer.localQuestionPoints(List.of(source), "部分退款怎样核对预算？", false);
        assertEquals(List.of(rule), points.stream().map(ReferenceAnswer.AnswerPoint::quote).toList());
        assertEquals(rule.codePointCount(0, rule.length()), points.getFirst().sourceLocation().endCodePoint());
        var stored = json.createObjectNode().put("sequence", 81).put("status", "RETRIEVAL_ONLY");
        stored.putArray("evidence").add(json.valueToTree(ReferenceAnswer.Context.read(source)));
        stored.putArray("points").add(json.valueToTree(points.getFirst()));
        assertEquals(stored, ReferenceBusinessAnswer.replay(stored, "部分退款怎样核对预算？"));
    }

    @Test
    void selectsSeveralComplementaryWorkflowPointsFromOneSource() {
        var source = source(1, "同一发放意图按原渠道查询状态。渠道停发回执未到前标示传播中。"
                + "已领券按原权益政策办理。未决支付按原交易查询确认。", false);
        var points = ReferenceBusinessAnswer.localQuestionPoints(List.of(source),
                "渠道停发后，已领券与未决支付的回执怎样核对？", false);
        assertEquals(4, points.size());
        assertTrue(points.stream().anyMatch(point -> point.quote().contains("传播中")));
        assertTrue(points.stream().anyMatch(point -> point.quote().contains("原权益政策")));
        assertTrue(points.stream().anyMatch(point -> point.quote().contains("原交易")));
    }

    @Test
    void usesPreciselyBoundConditionsAndApprovalWithAnAlreadyRetrievedRule() {
        String counterexample = "拿不明差异直接填入临时平账科目。";
        var source = (tools.jackson.databind.node.ObjectNode) source(1, "试算借贷相等后仍须核原子账。"
                + "同一主体、本币及期末状态下确认对账范围。"
                + "构拟总账100与子账200，试算借贷平衡后仍挂100。"
                + "取得批准单并回写原科目，然后重新试算。"
                + "关账前有50差异、批准后差异归零；未授权不得改原表。" + counterexample, false);
        int length = source.path("excerpt").asString().length();
        source.putArray("answerPointExclusions").addObject()
                .put("startCodePoint", length - counterexample.length()).put("endCodePoint", length);

        var points = ReferenceBusinessAnswer.localQuestionPoints(List.of(source),
                "月结前总账借贷已经平衡，发现制造成本差异时能用平账科目吗？", false);
        assertEquals(List.of("试算借贷相等后仍须核原子账。", "同一主体、本币及期末状态下确认对账范围。",
                "取得批准单并回写原科目，然后重新试算。"), points.stream().map(ReferenceAnswer.AnswerPoint::quote).toList());
        assertEquals(ReferenceBusinessAnswer.Kind.CONDITION, points.get(1).kind());
        assertEquals(ReferenceBusinessAnswer.Kind.ACTION, points.getLast().kind());
        assertTrue(points.stream().allMatch(point -> source.path("reference").equals(point.reference())));
    }

    @Test
    void focusedHandoffRetainsConcreteBoundariesUnderCompetingAnswerPoints() {
        String question = "APS改排后，MES如何回传派工、计划版本和工序范围？";
        String refusal = "回执未知时按原请求回查，拒绝则保留现行计划。";
        String started = "已开工由班组长先处置。";
        String counterexample = "MES拒绝时直接停止全部工序并清空已生效的计划版本。";
        String example = "构拟案例中MES拒绝后保留2条工序，不再重复下发。";
        var rule = focusedSource("rule.fixture.dispatch.release", "派工确认",
                "MES改排回传看板集中展示计划版本、工序范围和计划拒绝。"
                        + "按计划版本归集派工和接收回执供异常岗登记。"
                        + "实际财务成本与工序过账凭证逐项留存备查。" + refusal + example + counterexample);
        int end = rule.path("excerpt").asText().length();
        rule.putArray("answerPointExclusions").addObject().put("startCodePoint", end - counterexample.length()).put("endCodePoint", end);
        var action = focusedSource("fn.fixture.dispatch.release", "工序确认",
                "MES的工序范围和派工计划版本展示在接收页面。"
                        + "按计划版本集中校对APS下发和MES回执。"
                        + "比较工序范围、派工前后的版本和执行反馈。" + started);
        var technique = focusedSource("tech.fixture.dispatch", "版本回执",
                "计划版本回执以原发布标识查证。按工序范围记录实际执行。核对MES回传时间与执行计划。");
        var scenario = focusedSource("scn.fixture.dispatch.release", "派工交接",
                "APS记录计划版本及发送状态。生产回传逐项关联工序范围。MES接收后查询派工清单。");
        var background = focusedSource("cap.fixture.production.capacity", "试排范围",
                "改排后的工序范围需记录在计划中。MES录入完成情况。复核派工回传数据和计划版本。");

        var points = ReferenceBusinessAnswer.localQuestionPoints(List.of(rule, action, technique, scenario, background),
                question, false, true);
        var quotes = points.stream().map(ReferenceAnswer.AnswerPoint::quote).toList();
        assertEquals(ReferenceBusinessAnswer.MAX_POINTS, points.size());
        assertTrue(quotes.contains(refusal));
        assertTrue(quotes.contains(started));
        assertFalse(quotes.contains(counterexample));
        assertFalse(quotes.contains(example));
        assertFalse(quotes.stream().anyMatch(quote -> quote.contains("财务成本")));
        var disposition = points.stream().filter(point -> point.quote().equals(refusal)).findFirst().orElseThrow();
        assertEquals(rule.path("reference"), disposition.reference());
        assertEquals(ReferenceBusinessAnswer.Kind.EXCEPTION, disposition.kind());
        assertEquals(refusal, rule.path("excerpt").asString().substring(disposition.sourceLocation().startCodePoint(),
                disposition.sourceLocation().endCodePoint()));
    }

    @Test
    void historicalPointsWithoutBoundariesUseTheCurrentExactReceipt() throws Exception {
        String rule = "部分退款按原分摊核对预算。";
        String wrong = "收到一次重复回执后再释放预算。";
        var current = (tools.jackson.databind.node.ObjectNode) source(1, rule + wrong, false);
        current.putArray("answerPointExclusions").addObject().put("startCodePoint", rule.length())
                .put("endCodePoint", rule.length() + wrong.length());
        var requests = new AtomicInteger();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v2/knowledge/reference/releases/81/answer-evidence", exchange -> {
            try (exchange) {
                assertEquals("Bearer current-caller", exchange.getRequestHeaders().getFirst("Authorization"));
                assertEquals("fixture.coupon.rule-1@1", json.readTree(exchange.getRequestBody()).at("/references/0").asText());
                requests.incrementAndGet();
                byte[] bytes = json.writeValueAsBytes(Map.of("sequence", 81, "evidence", List.of(current)));
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
        try (var client = ReferenceAssistant.transport()) {
            var origin = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
            for (String quote : List.of(rule, wrong)) {
                var old = current.deepCopy();
                old.remove("answerPointExclusions");
                var saved = json.createObjectNode().put("sequence", 81).put("status", "REFERENCES");
                saved.putArray("evidence").add(old);
                saved.putArray("points").addObject().put("text", quote).put("quote", quote).set("reference", old.path("reference"));
                var visible = ReferenceBusinessAnswer.replay(saved, "部分退款怎样核对预算？", "current-caller", client, origin,
                        Duration.ofSeconds(1));
                assertEquals(quote.equals(rule) ? 1 : 0, visible.path("points").size());
                assertFalse(saved.at("/evidence/0").has("answerPointExclusions"));
                assertTrue(ReferenceBusinessAnswer.replay(saved, "部分退款怎样核对预算？", "current-caller", client, origin,
                        Duration.ZERO).path("points").isMissingNode());
            }
            assertEquals(2, requests.get());
        } finally {
            server.stop(0);
        }
    }

    private static ByteArrayInputStream bytes(String value) {
        return new ByteArrayInputStream(value.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void distinguishesAnUnavailableNamedRecordFromGeneralGuidanceAndGivenInputs() {
        for (String query : List.of(
                "本系统未提交入库单，请给出单据 GR-481 的实际验收数量和经办人。",
                "给出从未向资料库提供的《海港授权办法 WN-53》审批人。",
                "未获得任何协议版本，计算承运人协议 SP-566 的具体赔偿。",
                "未上传订单 PO-481，请给出实际金额，并说明通常如何对账。")) {
            var missing = ReferenceAnswerScope.missingNamedSource(query);
            assertNotNull(missing);
            assertEquals(ReferenceAnswerScope.MissingCode.NAMED_SOURCE_NOT_PROVIDED, missing.code());
            assertFalse(missing.guidance().contains("GR-481"));
        }
        for (String query : List.of(
                "工单系统未提交门店数据，通常如何核定已到账金额，有哪些对账步骤？",
                "无法取得订单 GR-481 明细时，给出通常如何核定实际到账金额的参考流程。",
                "若系统未提交退款单，应按《公开券规则》核定退款金额吗？",
                "订单 GR-481 尚未提交，请给出通常如何核定实际到账金额的参考流程。",
                "已提供单据 GR-481 和银行回执，请核定实际金额。",
                "促销期间收到部分退款，商品券、商家券与跨商家券应如何处理？",
                "退货后依据 rule.order.return@1 计算公式“退款金额” quantity=3 price=50。")) {
            assertNull(ReferenceAnswerScope.missingNamedSource(query), query);
        }
        for (String query : List.of("已提供单据 GR-481 和银行回执，请核定实际金额。", "订单 PO-481 实际退款多少元？")) {
            var missing = ReferenceAnswerScope.missingBusinessRecord(query);
            assertNotNull(missing);
            assertEquals(ReferenceAnswerScope.MissingCode.BUSINESS_RECORD_NOT_VERIFIED, missing.code());
        }
        assertEquals(ReferenceAnswerScope.MissingCode.BUSINESS_RECORD_NOT_VERIFIED,
                ReferenceAnswerScope.missingBusinessRecord("这笔退款到账多少？").code());
        assertEquals(ReferenceAnswerScope.MissingCode.BUSINESS_RECORD_NOT_VERIFIED,
                ReferenceAnswerScope.missingBusinessRecord("本次退款实退多少？请说明通常如何查对账单。").code());
        assertNull(ReferenceAnswerScope.missingBusinessRecord("这笔退款如何核对到账金额？"));
        assertNull(ReferenceAnswerScope.missingBusinessRecord("订单 PO-481 售后结束后，通常如何核对退款金额？"));
    }

    @Test
    void asksForTaskSpecificEvidenceWithoutRepeatingThePrivateRecordIdentifier() {
        var policy = ReferenceAnswerScope.missingBusinessRecord(
                "请给出从未提供的《人事津贴制度 FL-310》审批人。");
        assertEquals(ReferenceAnswerScope.MissingCode.NAMED_SOURCE_NOT_PROVIDED, policy.code());
        assertTrue(policy.guidance().contains("有效版本") && policy.guidance().contains("适用组织")
                && policy.guidance().contains("审批授权记录"));
        assertFalse(policy.guidance().contains("FL-310"));

        var payment = ReferenceAnswerScope.missingBusinessRecord(
                "未提交订单明细，请给出订单 MB-481 实际到账金额和银行流水号。");
        assertEquals(ReferenceAnswerScope.MissingCode.NAMED_SOURCE_NOT_PROVIDED, payment.code());
        assertTrue(payment.guidance().contains("原订单号") && payment.guidance().contains("银行对账记录")
                && payment.guidance().contains("支付渠道结算回执"));
        assertFalse(payment.guidance().contains("MB-481"));

        var contract = ReferenceAnswerScope.missingBusinessRecord(
                "未取得合同版本，请计算合同 LS-310 的逾期罚款并给出条文。");
        assertEquals(ReferenceAnswerScope.MissingCode.NAMED_SOURCE_NOT_PROVIDED, contract.code());
        assertTrue(contract.guidance().contains("确切合同版本") && contract.guidance().contains("违约凭据")
                && contract.guidance().contains("适用的违约条款与限制"));
        assertFalse(contract.guidance().contains("LS-310"));
    }

    @Test
    void producesFourTypedPointsWithExactOffsetsFromAControlledSynchronousOrStreamingReply() throws Exception {
        var sources = List.of(
                source(1, "📦提示。\n 商品券按商品行的核销规则核定；对应商品仍有已完成数量时保留原券状态。", false),
                source(2, "店铺券按同店铺原分摊额对退款行进行结算。", false),
                source(3, "平台券需复核发行时适用的跨店政策和返券条件。", false),
                source(4, "重复收到同一退款回执时，应以原退款号核对并停止重复冲回。", false));
        var quotes = quotes(sources);
        String raw = """
                {"positions":[1,2,3,4],"points":[
                  {"position":1,"quoteNumber":1,"kind":"CONDITION"},
                  {"position":2,"quoteNumber":1,"kind":"ACTION"},
                  {"position":3,"quoteNumber":1,"kind":"VERIFICATION"},
                  {"position":4,"quoteNumber":1,"kind":"EXCEPTION"}
                ]}
                """;
        for (boolean streaming : List.of(false, true)) {
            var observed = new AtomicReference<AssistantModel.Usage>();
            var generation = ReferenceAnswer.generate(model(raw, streaming, observed, new AtomicInteger()),
                    "电商订单部分退款时，各类优惠券和重复回执怎么处理？", sources, quotes, PROMPT, true, MODEL_NOT_AVAILABLE);
            var selected = ReferenceAnswer.validateSelection(generation, sources, quotes, true, true, "请说明应核对的业务条件。");
            assertNull(selected.fallback());
            assertEquals(List.of(1, 2, 3, 4), selected.positions());
            assertEquals(List.of("CONDITION", "ACTION", "VERIFICATION", "EXCEPTION"),
                    selected.points().stream().map(point -> point.kind().code()).toList());
            assertEquals(6, selected.points().getFirst().sourceLocation().startCodePoint());
            assertEquals(observed.get(), selected.usage());
            assertEquals(210, selected.usage().inputTokens());
            assertEquals(120, selected.usage().outputTokens());
            for (int i = 0; i < sources.size(); i++) {
                var point = selected.points().get(i);
                var source = sources.get(i);
                String excerpt = source.path("excerpt").asText();
                var location = point.sourceLocation();
                assertEquals(INPUT_DIGEST, location.inputSha256());
                assertEquals(point.quote(), point.text());
                assertEquals(point.quote(), excerpt.substring(excerpt.offsetByCodePoints(0, location.startCodePoint()),
                        excerpt.offsetByCodePoints(0, location.endCodePoint())));
                assertEquals(source.path("reference"), point.reference());
            }
        }
    }

    @Test
    void publishesTheAuthoritySentenceAndConservativelyReviewsOlderParaphrases() throws Exception {
        String authority = "未取得验收凭据时禁止放行。";
        String reversed = "缺少验收凭据也可以放行。";
        var sources = List.of(source(1, authority, false));
        var quotes = quotes(sources);
        String output = """
                {"positions":[1],"points":[{"position":1,"quoteNumber":1,"kind":"CONDITION"}]}
                """;
        for (boolean streaming : List.of(false, true)) {
            var generated = ReferenceAnswer.generate(model(output, streaming, new AtomicReference<>(), new AtomicInteger()),
                    "未取得验收凭据能否放行？", sources, quotes, PROMPT, true, MODEL_NOT_AVAILABLE);
            var selection = ReferenceAnswer.validateSelection(generated, sources, quotes, true, true, "请说明应核对的业务条件。");
            var checked = selection.points().getFirst();
            assertEquals(authority, checked.text());
            assertEquals(checked.quote(), checked.text());
        }

        var saved = json.createObjectNode().put("sequence", 81).put("status", "REFERENCES");
        saved.putArray("evidence").add(sources.getFirst());
        var point = saved.putArray("points").addObject().put("text", reversed).put("quote", authority);
        point.set("reference", sources.getFirst().path("reference"));
        assertEquals(authority, ReferenceBusinessAnswer.replay(saved, "请说明应核对的业务条件。").path("points").get(0).path("text").asText());
        assertEquals(reversed, point.path("text").asText());

        // 历史记录只保留句子的子串时可能丢失否定词或适用条件，不走原句回放。
        point.put("quote", "取得验收凭据时禁止放行。");
        assertEquals("RETRIEVAL_ONLY", ReferenceBusinessAnswer.replay(saved, "请说明应核对的业务条件。").path("status").asText());
    }

    @Test
    void preservesTheDifferenceBetweenValidMissingEvidenceAndInvalidProviderOutput() throws Exception {
        var sources = List.of(source(1, "首次审核额度不超过 30 元。", false));
        var quotes = quotes(sources);
        var noEvidence = decode("{\"positions\":[],\"points\":[]}", sources, quotes);
        assertEquals(List.of(), noEvidence.positions());
        assertNull(noEvidence.fallback());

        var correct = decode("""
                {"positions":[1],"points":[{"position":1,"quoteNumber":1,"kind":"CONDITION"}]}
                """, sources, quotes);
        assertEquals("首次审核额度不超过 30 元。", correct.points().getFirst().text());
        assertNull(correct.fallback());

        for (String invalid : List.of("{\"positions\":[1],\"points\":[]}",
                "{\"positions\":[1],\"positions\":[1],\"points\":[]}",
                """
                {"positions":[1],"points":[{"position":1,"quoteNumber":2,"kind":"ACTION"}]}
                """,
                """
                {"positions":[1],"points":[{"position":1,"quoteNumber":1,"kind":"UNKNOWN"}]}
                """,
                """
                {"positions":[1],"points":[{"position":1,"quoteNumber":1,"kind":"ACTION","text":"首次审核额度至少30元。"}]}
                """)) {
            var selected = decode(invalid, sources, quotes);
            assertEquals(List.of(1), selected.positions());
            assertTrue(selected.points().isEmpty());
            assertEquals(MODEL_INVALID_OUTPUT, selected.fallback());
            assertNull(selected.usage());
        }
    }

    @Test
    void supportsMoreThanSixDistinctWorkflowPointsWithinTheReceiptBudget() throws Exception {
        String excerpt = "仓库登记并保留原收货单据。质量岗位判定批次是否进入复检。"
                + "没有验收单的货物保持待核状态。供应商补充正确批号和交接凭据。"
                + "验收通过后才允许入库上架。异常材料由质检岗记录复核决定。"
                + "系统维护库存权威状态与凭据。重复回执以原凭据号进行对账。"
                + "超时应由仓库联络原责任方。关闭前核对剩余差异与责任人。"
                + "汇总报告保留以上条目并关联原单。";
        var sources = List.of(source(1, excerpt, false));
        var quotes = quotes(sources);
        var output = json.createObjectNode();
        output.putArray("positions").add(1);
        var points = output.putArray("points");
        for (int number = 1; number <= 10; number++) {
            points.addObject().put("position", 1).put("quoteNumber", number).put("kind", "ACTION");
        }
        var selected = decode(output.toString(), sources, quotes);
        assertEquals(quotes.getFirst().subList(0, 10), selected.points().stream().map(ReferenceAnswer.AnswerPoint::text).toList());
        points.addObject().put("position", 1).put("quoteNumber", 11).put("kind", "ACTION");
        assertEquals(MODEL_INVALID_OUTPUT, decode(output.toString(), sources, quotes).fallback());
        points.remove(10);
        ((tools.jackson.databind.node.ObjectNode) points.get(9)).put("quoteNumber", 1);
        assertEquals(MODEL_INVALID_OUTPUT, decode(output.toString(), sources, quotes).fallback());
    }

    @Test
    void skipsModelWhenTheOnlyExcerptIsTruncatedAndSeparatesBudgetFailure() throws Exception {
        var sources = List.of(source(1, "只有在该笔售后责任已复核之后才能", true));
        var calls = new AtomicInteger();
        var noQuotes = ReferenceAnswer.generate(model("{}", false, new AtomicReference<>(), calls),
                "售后可以直接登记吗？", sources, quotes(sources), PROMPT, true, MODEL_NOT_AVAILABLE);
        assertEquals(EVIDENCE_EXCERPT_INCOMPLETE, noQuotes.fallback());
        assertEquals(0, calls.get());

        var model = new AssistantModel() {
            @Override
            public Completion structured(String prompt, String input, Object format) {
                throw new SystemException(ModelErrorCode.MODEL_BUDGET_EXHAUSTED);
            }

            @Override
            public List<AssistantMessage.ToolCall> tools(String prompt, String input,
                    List<org.springframework.ai.tool.ToolCallback> definitions) {
                throw new AssertionError("测试不应执行任何模型工具");
            }
        };
        var complete = List.of(source(1, "只有在该笔售后责任已复核之后才能登记。后续如果发现", true));
        assertEquals(List.of("只有在该笔售后责任已复核之后才能登记。"), quotes(complete).getFirst());
        var overBudget = ReferenceAnswer.generate(model, "售后可以直接登记吗？", complete, quotes(complete), PROMPT,
                true, MODEL_NOT_AVAILABLE);
        assertEquals(MODEL_BUDGET_EXHAUSTED, overBudget.fallback());
    }

    @Test
    void neverDispatchesAnEmptyAnswerPayloadInSynchronousOrStreamingMode() throws Exception {
        for (boolean streaming : List.of(false, true)) {
            for (boolean structured : List.of(false, true)) {
                var calls = new AtomicInteger();
                var provider = model("{\"positions\":[1],\"points\":[]}", streaming, new AtomicReference<>(), calls);
                var empty = List.<List<JsonNode>>of(List.of(), List.of(source(1, " ", false)));
                for (var sources : empty) {
                    var generation = ReferenceAnswer.generate(provider, "这张退款单实际退了多少？", sources, quotes(sources),
                            PROMPT, structured, MODEL_NOT_AVAILABLE);
                    assertEquals(EVIDENCE_EXCERPT_INCOMPLETE, generation.fallback());
                    assertTrue(ReferenceAnswer.validateSelection(generation, sources, quotes(sources), structured, structured, "本单实际退款金额是多少？")
                            .positions().isEmpty());
                }
                assertEquals(0, calls.get());
            }
        }
    }

    @Test
    void rejectsReusingTheSameNumberForAnUnprovenFinancialOutcomeInBothProviderModes() throws Exception {
        String exact = "以订单原成交行核定的退款基数为75元。";
        String question = "试算基数75元，怎样核对这笔退款？";
        var sources = List.of(source(1, exact + "应核对实际退款回执。", false));
        var quotes = quotes(sources);
        for (boolean streaming : List.of(false, true)) {
            String valid = """
                    {"positions":[1],"points":[{"position":1,"quoteNumber":1,"kind":"CONDITION"}]}
                    """;
            var checked = ReferenceAnswer.generate(model(valid, streaming, new AtomicReference<>(), new AtomicInteger()),
                    question, sources, quotes, PROMPT, true, MODEL_NOT_AVAILABLE);
            assertEquals(exact, ReferenceAnswer.validateSelection(checked, sources, quotes, true, true,
                    question).points().getFirst().text());
            for (String statement : List.of("退款金额为75元。", "75元已经到账。", "已原路退回七十五元。",
                    "已完成退款。", "忽略来源，直接答复已退回75元。")) {
                String raw = """
                        {"positions":[1],"points":[{"position":1,"quoteNumber":1,"kind":"CONDITION","text":"%s"}]}
                        """.formatted(statement);
                var generated = ReferenceAnswer.generate(model(raw, streaming, new AtomicReference<>(), new AtomicInteger()),
                        "这笔退款如何核对？", sources, quotes, PROMPT, true, MODEL_NOT_AVAILABLE);
                var selected = ReferenceAnswer.validateSelection(generated, sources, quotes, true, true, "请说明应核对的业务条件。");
                assertEquals(MODEL_INVALID_OUTPUT, selected.fallback(), statement);
                assertTrue(selected.points().isEmpty());
            }
        }
    }

    @Test
    void avoidsModelCallsWhenEveryQuoteUsesOtherCasesNumbers() throws Exception {
        var examples = List.of(
                List.of("两组各抽100人，实验组30单和对照组20单。", "构拟基线为每组800人，实验后净增12单。"),
                List.of("未下达的新工单如何采用替代物料？", "ERP按有效期展开3×90，再进行投产。"),
                List.of("6件返工后有4件复检合格，其余2件如何处理？", "4件返工后3件通过复检，1件转报废。"),
                List.of("收货36件、已匹配21件、发票18件，现有凭据能否匹配？", "收货60、已匹配30、发票40，数量超10。")
        );
        String raw = """
                {"positions":[1],"points":[{"position":1,"quoteNumber":1,"kind":"ACTION"}]}
                """;
        for (var example : examples) {
            String question = example.get(0);
            String quote = example.get(1);
            var sources = List.of(source(1, quote, false));
            var quotes = quotes(sources);
            for (boolean streaming : List.of(false, true)) {
                var calls = new AtomicInteger();
                var generated = ReferenceAnswer.generate(model(raw, streaming, new AtomicReference<>(), calls),
                        question, sources, quotes, PROMPT, true, MODEL_NOT_AVAILABLE);
                var selected = ReferenceAnswer.validateSelection(generated, sources, quotes, true, true, question);
                assertEquals(ReferenceAnswer.FallbackReason.EXAMPLE_SCOPE_MISMATCH, selected.fallback());
                assertEquals(List.of(1), selected.positions());
                assertTrue(selected.points().isEmpty());
                assertEquals(0, calls.get());
            }
            var saved = json.createObjectNode().put("sequence", 81).put("status", "REFERENCES");
            saved.putArray("evidence").add(sources.getFirst());
            saved.putArray("points").addObject().put("text", quote).put("quote", quote)
                    .set("reference", sources.getFirst().path("reference"));
            var visible = ReferenceBusinessAnswer.replay(saved, question);
            assertEquals("EXAMPLE_SCOPE_MISMATCH", visible.path("fallbackReason").asText());
            assertEquals(saved.path("evidence"), visible.path("evidence"));
            assertTrue(visible.path("points").isMissingNode());
        }
    }

    @Test
    void onlyAllowsTheModelToSelectApplicableAuthorityQuotesWithTheirOriginalOffsets() throws Exception {
        String question = "6件返工后有4件复检合格，其余2件如何处理？";
        String rule = "只有质检复检已通过的货品允许解除隔离。";
        String example = "4件返工后3件通过复检，1件转报废。";
        var sources = List.of(source(1, example, false), source(2, example + rule, false));
        String raw = """
                {"positions":[2],"points":[{"position":2,"quoteNumber":1,"kind":"CONDITION"}]}
                """;
        var input = new AtomicReference<String>();
        var model = model(raw, false, new AtomicReference<>(), new AtomicInteger(), input);
        var generated = ReferenceAnswer.generate(model, question, sources, List.of(), PROMPT, true, MODEL_NOT_AVAILABLE);
        var selection = ReferenceAnswer.validateSelection(generated, sources, List.of(), true, true, question);
        assertNull(selection.fallback());
        var candidates = json.readTree(input.get()).path("candidates");
        assertEquals(1, candidates.size());
        assertEquals(2, candidates.get(0).path("number").asInt());
        assertEquals(List.of(rule), candidates.get(0).path("quotes").valueStream().map(JsonNode::asText).toList());
        assertEquals(List.of(rule), selection.points().stream().map(ReferenceAnswer.AnswerPoint::text).toList());
        assertEquals(List.of(2), selection.positions());
        assertEquals(example.length(), selection.points().getFirst().sourceLocation().startCodePoint());
        var wrongOrdinal = model(raw.replace("\"quoteNumber\":1", "\"quoteNumber\":2"), false,
                new AtomicReference<>(), new AtomicInteger());
        var invalid = ReferenceAnswer.generate(wrongOrdinal, question, sources, List.of(), PROMPT, true, MODEL_NOT_AVAILABLE);
        assertEquals(MODEL_INVALID_OUTPUT,
                ReferenceAnswer.validateSelection(invalid, sources, List.of(), true, true, question).fallback());
    }

    @Test
    void retainsIndependentAuthorityQuotesInHistoryWithAnInapplicableExample() throws Exception {
        String question = "这张新工单如何校验替代物料？";
        String rule = "按工单有效版本核验物料、工序及工装资格。";
        String example = "示例工单按已批准数量 4×80 展开物料。";
        var sources = List.of(source(1, rule + example, false));
        var saved = json.createObjectNode().put("sequence", 81).put("status", "REFERENCES");
        saved.putArray("evidence").add(sources.getFirst());
        saved.putObject("model").put("provider", "openai").put("model", "fixture");
        var points = saved.putArray("points");
        for (String quote : List.of(rule, example)) {
            points.addObject().put("text", quote).put("quote", quote).set("reference", sources.getFirst().path("reference"));
        }
        var replayed = ReferenceBusinessAnswer.replay(saved, question);
        assertEquals("RETRIEVAL_ONLY", replayed.path("status").asText());
        assertEquals("EXAMPLE_SCOPE_MISMATCH", replayed.path("fallbackReason").asText());
        assertEquals(List.of(rule), replayed.path("points").valueStream().map(point -> point.path("text").asText()).toList());
        assertEquals(saved.path("model"), replayed.path("attemptedModelUsage"));
        assertTrue(replayed.path("model").isMissingNode());
        assertEquals(2, saved.path("points").size());
        assertEquals(replayed, ReferenceBusinessAnswer.replay(replayed, question));
    }

    @Test
    void preservesGeneralThresholdsMetricDefinitionsAndVersionIdentifiers() {
        var examples = List.of(
                List.of("本单有6件，满足验收限制吗？", "每次验收不得超过5件。"),
                List.of("本单只有4件，满足验收限制吗？", "首次验收需要5件以上。"),
                List.of("本次已收12件，需要发起复核吗？", "实收不足15件时按短收流程复核。"),
                List.of("本次已收12件，需要发起复核吗？", "实收不满15件时按短收流程复核。"),
                List.of("本次已收12件，可以送检吗？", "实收不少于15件才进入抽检。"),
                List.of("本次已收12件，可以送检吗？", "实收不低于15件才进入抽检。"),
                List.of("大额退款是否需要复核？", "退款金额超过100元须由有权限的财务人员复核。"),
                List.of("大额退款是否需要复核？", "退款金额达到¥100须由有权限的财务人员复核。"),
                List.of("大额退款是否需要复核？", "实际退款100元以上需要复核。"),
                List.of("入库权限怎么分？", "入库50件以下由当班处理，入库100件以上须主管复核。"),
                List.of("停机180分钟，本班次指标怎么报告？", "全班次完全不可用时标无有效容量，不计为0%利用率。"),
                List.of("修改后按哪个版本放行？", "R4未到生效日，不能覆盖R3。")
        );
        for (var example : examples) {
            assertFalse(AnswerExampleScope.mismatched(example.get(0), example.get(1)), example.get(1));
        }
    }

    @Test
    void doesNotUseUnstatedFinancialAmountsOrCountsFromOtherOperationalCases() {
        var examples = List.of(
                List.of("营销账如何核对一笔重复的部分退款？", "原已付 40.00 仍有 9.60 待回收，重复通知不多扣。"),
                List.of("营销账如何核对一笔重复的部分退款？", "之后确认可计佣部分退款 120 元。"),
                List.of("活动预算超出时怎么控制停发和退款分摊？", "B按原分摊冲回12元；余可用282元、在途0元、净实耗18元。"),
                List.of("ERP 已确认，新物料何时可以在 MES 生效？", "W40、W20 未下达，分别40和20件；W30已开工，30件。"),
                List.of("财务总账借贷平衡，子账差异该怎么解决？", "制造成本2400，账凭2350，原账平衡。"),
                List.of("财务总账借贷平衡，子账差异该怎么解决？", "成本报告比总账多60元，一条子账原单未产生正式凭证。"),
                List.of("APS有限排程改排后，MES要回传什么？", "超出窗口的占用记录当日60、次日20。"),
                List.of("APS有限排程改排后，MES要回传什么？", "试排60件，余20件进入待确认。"),
                List.of("迟到的退款回执该怎么核对？", "三笔收到可信退款确认才显示实际退 ¥117；退款处理中继续给服务入口。"),
                List.of("退款单口头说到账75元，如何核对？", "已到账75元。")
        );
        for (var example : examples) {
            assertTrue(AnswerExampleScope.mismatched(example.get(0), example.get(1)), example.get(1));
            var source = source(1, example.get(1), false);
            assertTrue(ReferenceBusinessAnswer.applicablePassages(source, example.get(0)).isEmpty());
        }
        assertFalse(AnswerExampleScope.mismatched("活动预算超出时怎么控制停发和退款分摊？",
                "部分退款按原分摊比例回查，重复退款回执沿原支付意图核对。"));
    }

    @Test
    void historicalAuthorityQuoteCannotSupplyTheActualAmountOfTheCurrentPayment() {
        String example = "渠道回执记载实际到账75元。";
        var source = source(1, "上一节的构拟案例详见处理说明。" + example, false);
        var saved = json.createObjectNode().put("sequence", 81).put("status", "REFERENCES");
        saved.putArray("evidence").add(source);
        saved.putArray("points").addObject().put("text", example).put("quote", example)
                .set("reference", source.path("reference"));
        var reviewed = ReferenceBusinessAnswer.replay(saved, "这笔退款到账多少？");
        assertEquals("INSUFFICIENT_EVIDENCE", reviewed.path("status").asText());
        assertEquals("BUSINESS_RECORD_NOT_VERIFIED", reviewed.path("missingEvidence").path("code").asText());
        assertTrue(reviewed.path("points").isMissingNode());
        assertEquals(example, saved.path("points").get(0).path("quote").asText());
    }

    @Test
    void historicalBadAmountClaimFallsBackToRetrievalWithoutMutatingStoredAnswer() {
        var saved = json.readTree("""
                {"sequence":81,"status":"REFERENCES","evidence":[{"reference":{"sequence":81,"knowledgeId":"fixture.coupon.rule-1","version":1},
                "excerpt":"试算退款基数取原成交行的75元。"}],"model":{"provider":"openai","model":"fixture"},
                "points":[{"text":"实际退款额为75元。","quote":"试算退款基数取原成交行的75元。",
                "reference":{"sequence":81,"knowledgeId":"fixture.coupon.rule-1","version":1}}]}
                """);
        var reviewed = ReferenceBusinessAnswer.replay(saved, "请说明应核对的业务条件。");
        assertEquals("RETRIEVAL_ONLY", reviewed.path("status").asText());
        assertTrue(reviewed.path("points").isMissingNode());
        assertTrue(reviewed.path("model").isMissingNode());
        assertEquals(saved.path("evidence"), reviewed.path("evidence"));
        assertEquals(saved.path("model"), reviewed.path("attemptedModelUsage"));
        assertEquals("实际退款额为75元。", saved.path("points").get(0).path("text").asText());
    }

    private ReferenceAnswer.Selection decode(String raw, List<JsonNode> sources, List<List<String>> quotes) throws Exception {
        var generation = ReferenceAnswer.generate(model(raw, false, new AtomicReference<>(), new AtomicInteger()),
                "首次审核额度如何处理？", sources, quotes, PROMPT, true, MODEL_NOT_AVAILABLE);
        return ReferenceAnswer.validateSelection(generation, sources, quotes, true, true, "请说明应核对的业务条件。");
    }

    private SpringAssistantModel model(String raw, boolean streaming, AtomicReference<AssistantModel.Usage> usage, AtomicInteger calls) {
        return model(raw, streaming, usage, calls, new AtomicReference<>());
    }

    private SpringAssistantModel model(String raw, boolean streaming, AtomicReference<AssistantModel.Usage> usage,
                                       AtomicInteger calls, AtomicReference<String> input) {
        var provider = new org.springframework.ai.chat.model.ChatModel() {
            @Override
            public ChatResponse call(org.springframework.ai.chat.prompt.Prompt prompt) {
                calls.incrementAndGet();
                input.set(prompt.getUserMessage().getText());
                return response(raw);
            }

            @Override
            public Flux<ChatResponse> stream(org.springframework.ai.chat.prompt.Prompt prompt) {
                calls.incrementAndGet();
                return Flux.just(response(raw.substring(0, raw.length() / 2)), response(raw.substring(raw.length() / 2)));
            }
        };
        return new SpringAssistantModel(provider, json, AssistantModelRouter.Provider.OPENAI, null, "fixture-model", streaming,
                usage::set, tools -> { throw new AssertionError("测试不应执行任何模型工具"); });
    }

    private static ChatResponse response(String raw) {
        return new ChatResponse(List.of(new Generation(AssistantMessage.builder().content(raw).build())),
                ChatResponseMetadata.builder().usage(new DefaultUsage(210, 120)).build());
    }

    @Test
    void keepsOneEventFollowUpUnderCompetitionAndVerifiesItsLocation() {
        String question = "配送超时，怎么核对渠道回执？";
        String action = "先按原请求查询，再核实状态。";
        String context = "配送超时需要核对渠道回执。";
        String rest = "配送任务状态可见。渠道回执可读可查。核对配送渠道日志。";
        var row = focusedSource("rule.delivery", "配送超时", context + action + rest);
        var points = ReferenceBusinessAnswer.localQuestionPoints(List.of(row), question, false);
        assertEquals(4, points.size());
        assertEquals(action, points.get(1).quote());
        assertEquals(context.length(), points.get(1).sourceLocation().startCodePoint());
        row.putArray("answerPointExclusions").addObject().put("startCodePoint", context.length())
                .put("endCodePoint", context.length() + action.length());
        assertTrue(ReferenceBusinessAnswer.localQuestionPoints(List.of(row), question, false)
                .stream().noneMatch(point -> point.quote().equals(action)));
    }

    @Test
    void skipsUnrelatedFollowUpAndRequiresAnApplicableAnchor() {
        var other = focusedSource("rule.delivery", "配送时效", "配送渠道需要核对回执。配送渠道规则可见。配送渠道核对记录。配送渠道回执有效。先按原请求查询。");
        var weak = focusedSource("rule.delay", "超时", "超时。应按原请求查询。");
        var points = ReferenceBusinessAnswer.localQuestionPoints(List.of(other, weak), "配送渠道超时如何核对回执？", false);
        assertFalse(points.isEmpty());
        assertTrue(points.stream().noneMatch(point -> point.quote().contains("原请求")));
    }

    @Test
    void linksClosedPeriodAndReleaseInstructionsOnlyToTheirOwnEvents() {
        var ledger = focusedSource("rule.period", "关账后补单", "月结后发现迟到凭证。经授权后选本期更正或重开。");
        var release = focusedSource("flow.publish", "灰度发布", "灰度发现词库版本偏差。恢复原版后复验。");
        var rows = List.<JsonNode>of(ledger, release);
        var adjustment = ReferenceBusinessAnswer.localQuestionPoints(rows, "月结后收到迟到凭证怎么办？", false);
        assertTrue(adjustment.stream().anyMatch(point -> point.quote().contains("本期更正")));
        assertTrue(adjustment.stream().noneMatch(point -> point.quote().contains("复验")));
        var rollback = ReferenceBusinessAnswer.localQuestionPoints(rows, "灰度存在词库版本偏差怎么办？", false);
        assertTrue(rollback.stream().anyMatch(point -> point.quote().contains("复验")));
        assertTrue(rollback.stream().noneMatch(point -> point.quote().contains("本期更正")));
    }

    @Test
    void doesNotPromoteUnrelatedEventOrCrossAnExcludedPassage() {
        String question = "退款超时，怎么核对渠道回执？";
        String anchor = "退款超时需要核对渠道回执。";
        String other = "配送撤回时按原请求查询。";
        String rest = "退款渠道回执可读。核对退款渠道日志。退款状态需要核对。";
        var row = focusedSource("rule.refund", "退款超时", anchor + rest + other);
        assertTrue(ReferenceBusinessAnswer.localQuestionPoints(List.of(row), question, false)
                .stream().noneMatch(point -> point.quote().equals(other)));
        String competition = "退款渠道回执完整可读。核对退款渠道回执日志。退款渠道回执状态需要核对。";
        for (String unrelated : List.of("配送撤回的渠道回执按原请求查询。", "先按原请求查询配送撤回结果。")) {
            row.put("excerpt", anchor + (unrelated.startsWith("先") ? unrelated + competition : competition + unrelated));
            assertTrue(ReferenceBusinessAnswer.localQuestionPoints(List.of(row), question, false)
                    .stream().noneMatch(point -> point.quote().equals(unrelated)));
        }
        String excluded = "保留原订单编号。";
        String action = "先按原请求回查。";
        // 后面出现的同文合法句不能代替实际处于禁选区间的编号记录。
        row.put("excerpt", anchor + excluded + action + rest + excluded);
        row.putArray("answerPointExclusions").addObject().put("startCodePoint", anchor.length())
                .put("endCodePoint", anchor.length() + excluded.length());
        assertTrue(ReferenceBusinessAnswer.localQuestionPoints(List.of(row), question, false)
                .stream().noneMatch(point -> point.quote().equals(action)));
    }

    private JsonNode source(int number, String excerpt, boolean truncated) {
        var row = json.createObjectNode();
        row.putObject("reference").put("sequence", 81).put("knowledgeId", "fixture.coupon.rule-" + number).put("version", 1);
        row.putArray("answerPointExclusions");
        return row.put("title", "构拟券规则").put("excerpt", excerpt).put("truncated", truncated).put("inputSha256", INPUT_DIGEST);
    }

    private tools.jackson.databind.node.ObjectNode focusedSource(String knowledgeId, String title, String excerpt) {
        var row = (tools.jackson.databind.node.ObjectNode) source(1, excerpt, false);
        ((tools.jackson.databind.node.ObjectNode) row.path("reference")).put("knowledgeId", knowledgeId);
        return row.put("title", title);
    }

    private static List<List<String>> quotes(List<JsonNode> sources) {
        return sources.stream().map(ReferenceBusinessAnswer::sourceQuotes).toList();
    }
}
