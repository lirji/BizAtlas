package bizatlas.v2.assistant.history;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SessionContextBuilderTest {
    @Test
    void budgetsPublishedConversationSourcesAndKeepsOlderRelevantConditions() {
        var turns = new ArrayList<SessionContextBuilder.Source>();
        for (int index = 0; index < 12; index++) {
            turns.add(new SessionContextBuilder.Source("turn-" + index, "核对单据来源" + index));
        }
        turns.add(new SessionContextBuilder.Source("scope", "统一电商支持优惠券和虚拟权益。后续说明必须留在原回合。"));
        String question = "继续完善统一电商售后。";
        var context = SessionContextBuilder.build(7, question, "question", turns);

        assertEquals(7, context.generation());
        assertEquals(8, context.recentQuestions().size());
        assertEquals("核对单据来源0", context.recentQuestions().getLast());
        assertEquals("统一电商支持优惠券和虚拟权益", context.summary().getFirst());
        assertEquals(context.recentQuestions().size() + context.summary().size(), context.sourceCount());
        assertFalse(context.summary().stream().anyMatch(text -> text.contains("后续说明")));
        assertTrue(context.estimatedTokens() + question.getBytes(StandardCharsets.UTF_8).length + 8 <= 512);
        assertTrue(context.lexicalQuery(question, 128).contains("优惠券和虚拟权益"));
    }

    @Test
    void repeatedQuestionsAndLargeCurrentInputShrinkTheShortWindow() {
        String repeat = "说明退款与渠道凭据的关系。";
        var turns = List.of(new SessionContextBuilder.Source("one", repeat), new SessionContextBuilder.Source("two", repeat),
                new SessionContextBuilder.Source("three", "核对待确认条件。"));
        var context = SessionContextBuilder.build(4, repeat, "question", turns);
        assertEquals(List.of("核对待确认条件。"), context.recentQuestions());
        assertFalse(SessionContextBuilder.build(4, "问".repeat(128) + "业务数据".repeat(10), "question", turns).used());
        assertTrue(SessionContextBuilder.build(4, "问".repeat(128) + "业务数据".repeat(10), "system-planning", turns).used());
    }

    @Test
    void givesSelectedPersonalAndProjectSourcesTheirOwnLexicalSpace() {
        String question = "继续分析售后";
        var session = SessionContextBuilder.build(2, question, "system-planning",
                List.of(new SessionContextBuilder.Source("recent", "上一问讨论库存联动")));
        var personal = SessionContextBuilder.withSelectedSource(session, question, "system-planning", "个人偏好使用虚拟权益");
        var project = SessionContextBuilder.withSelectedSource(personal, question, "system-planning", "项目目标覆盖门店退货");
        String query = project.lexicalQuery(question, 128);
        assertTrue(query.startsWith(question));
        assertTrue(query.contains("库存联动"));
        assertTrue(query.contains("虚拟权益"));
        assertTrue(query.contains("门店退货"));
        assertTrue(query.length() <= 128);
    }

    @Test
    void neverSplitsAnAstralCharacterWhenBuildingTheLexicalQuery() {
        var context = new SessionContextBuilder.Context(1, List.of("🔎原支付单"), List.of(), 30, 1);
        assertEquals("补查", context.lexicalQuery("补查", 4));
        assertEquals("补查 🔎", context.lexicalQuery("补查", 5));
        assertEquals("补查", SessionContextBuilder.Context.empty().lexicalQuery("补查", 128));
    }
}
