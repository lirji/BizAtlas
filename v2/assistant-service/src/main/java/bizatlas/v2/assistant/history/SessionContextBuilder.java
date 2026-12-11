package bizatlas.v2.assistant.history;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;

/** 只装配已授权会话中的用户问题。压缩片段用于本地检索，不能据此确认业务事实。 */
public final class SessionContextBuilder {
    private static final int MAX_RECENT = 8;
    private static final int MAX_SUMMARY = 4;
    private static final int MAX_SOURCE_CODE_POINTS = 96;
    private static final int MAX_SUMMARY_CODE_POINTS = 36;
    private static final int QUESTION_BUDGET = 512;
    private static final int PLANNING_BUDGET = 768;
    private static final int MESSAGE_OVERHEAD = 8;
    private static final Pattern SENTENCE = Pattern.compile("[。！？!?；;\\r\\n]");

    private SessionContextBuilder() {}

    /** 为当前问题和消息封装预留空间。UTF-8 字节是本地窗口的保守 Token 估算。 */
    static Context build(long generation, String question, String workMode, List<Source> newestFirst) {
        int limit = "question".equals(workMode) ? QUESTION_BUDGET : PLANNING_BUDGET;
        int available = Math.max(0, limit - cost(question));
        int recentBudget = available * 2 / 3;
        var recent = new ArrayList<Message>();
        var older = new ArrayList<String>();
        var seen = new HashSet<String>();
        seen.add(question.strip());
        int estimated = 0;
        for (var source : newestFirst) {
            String text = prefix(source.question().strip(), MAX_SOURCE_CODE_POINTS);
            if (text.isBlank() || !seen.add(text)) continue;
            int tokens = cost(text);
            if (recent.size() < MAX_RECENT && estimated + tokens <= recentBudget) {
                recent.add(new UserMessage(text));
                estimated += tokens;
            } else {
                String excerpt = prefix(SENTENCE.split(text, 2)[0].strip(), MAX_SUMMARY_CODE_POINTS);
                if (!excerpt.isBlank() && !older.contains(excerpt)) older.add(excerpt);
            }
        }

        // 摘要按当前问题选取有重合词项的旧用户原文。等分保留较近原问题，避免编造事实。
        older.sort(Comparator.comparingInt((String hint) -> overlap(question, hint)).reversed());
        var summary = new ArrayList<String>();
        for (var hint : older) {
            int tokens = cost(hint);
            if (summary.size() == MAX_SUMMARY) break;
            if (estimated + tokens > available) continue;
            summary.add(hint);
            estimated += tokens;
        }

        // Spring AI 窗口只在本次请求内读取，数据库回合保持唯一权威，模型消息不会写入。
        ChatMemory memory = MessageWindowChatMemory.builder().maxMessages(MAX_RECENT).build();
        String contextId = UUID.randomUUID().toString();
        memory.add(contextId, recent.reversed());
        var window = memory.get(contextId).stream().map(Message::getText).toList();
        return new Context(generation, window, List.copyOf(summary), estimated, window.size() + summary.size());
    }

    /** 明确选中并已授权的内容参与本地检索，较长时给它让出其他旧上下文的预算。 */
    public static Context withSelectedSource(Context window, String question, String mode, String text) {
        String hint = prefix(SENTENCE.split(text.strip(), 2)[0].strip(), MAX_SUMMARY_CODE_POINTS);
        if (hint.isBlank()) hint = prefix(text.strip(), MAX_SUMMARY_CODE_POINTS);
        int available = ("question".equals(mode) ? QUESTION_BUDGET : PLANNING_BUDGET) - cost(question);
        while (!hint.isEmpty() && cost(hint) > available) {
            hint = hint.substring(0, hint.offsetByCodePoints(hint.length(), -1));
        }
        if (hint.isBlank()) return window;
        int tokens = cost(hint);
        if (window.estimatedTokens() + tokens > available) {
            return new Context(window.generation(), List.of(), List.of(hint), tokens, 1, window.localOnly());
        }
        var summary = new ArrayList<String>();
        summary.add(hint);
        summary.addAll(window.summary());
        return new Context(window.generation(), window.recentQuestions(), List.copyOf(summary),
                window.estimatedTokens() + tokens, window.sourceCount() + 1, window.localOnly());
    }

    private static int cost(String text) {
        return text.getBytes(StandardCharsets.UTF_8).length + MESSAGE_OVERHEAD;
    }

    private static int overlap(String question, String candidate) {
        var terms = new HashSet<Integer>();
        question.codePoints().filter(Character::isLetterOrDigit).forEach(terms::add);
        return (int) candidate.codePoints().distinct().filter(terms::contains).count();
    }

    private static String prefix(String text, int codePoints) {
        return text.substring(0, text.offsetByCodePoints(0, Math.min(codePoints, text.codePointCount(0, text.length()))));
    }

    /** 精确回合标识仅留在本机。派生窗口不读取助手回答或工具正文。 */
    record Source(String turnId, String question) {}

    /** 通过已验证会话读取的只读窗口，禁止进入外部模型、向量、工具指令和公开日志。 */
    public record Context(long generation, List<String> recentQuestions, List<String> summary,
                          int estimatedTokens, int sourceCount, boolean localOnly) {
        public Context(long generation, List<String> recentQuestions, List<String> summary, int estimatedTokens, int sourceCount) {
            this(generation, recentQuestions, summary, estimatedTokens, sourceCount, false);
        }

        /** 本轮包含待审的本人陈述，外部模型和向量检索均不得接收。 */
        public Context onlyLocal() {
            return new Context(generation, recentQuestions, summary, estimatedTokens, sourceCount, true);
        }

        public static Context empty() {
            return new Context(0, List.of(), List.of(), 0, 0);
        }

        public boolean used() {
            return sourceCount > 0;
        }

        /** 本轮问题不截断，当前会话与最多两个选中或压缩来源分享剩余词法长度。 */
        public String lexicalQuery(String question, int limit) {
            var candidates = new ArrayList<String>();
            if (!recentQuestions.isEmpty()) candidates.add(recentQuestions.getLast());
            candidates.addAll(summary.stream().limit(2).toList());
            var hints = candidates.stream().filter(hint -> !hint.isBlank() && !question.contains(hint)).distinct().toList();
            String query = question;
            for (int index = 0; index < hints.size() && limit - query.length() > 2; index++) {
                int share = (limit - query.length()) / (hints.size() - index);
                query = append(query, hints.get(index), query.length() + share);
            }
            return query;
        }

        private static String append(String base, String extra, int limit) {
            if (extra.isBlank() || base.contains(extra) || base.length() + 1 >= limit) return base;
            int length = Math.min(extra.length(), limit - base.length() - 1);
            if (Character.isHighSurrogate(extra.charAt(length - 1))) length--;
            return length == 0 ? base : base + " " + extra.substring(0, length);
        }
    }
}
