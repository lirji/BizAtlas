package bizatlas.v2.assistant.history;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import bizatlas.v2.assistant.history.AssistantHistorySql.Owner;
import bizatlas.v2.assistant.history.AssistantPersonalMemory.MemoryCategory;

/** 本机只从语气明确的本人陈述提取候选，相关性计算不调用模型或使用向量索引。 */
final class AssistantMemoryLanguage {
    private static final Pattern DECLARATION = Pattern.compile(
            "^(我(?:的)?(?:偏好|习惯|要求|需求|确认(?:事实|决策)?|决定)|已确认决策|已核实事实|明确需求)"
            + "\\s*(?:[（(【\\[]([^）)】\\]]{2,40})[）)】\\]])?\\s*[：:]?\\s*(.+)$");
    private static final Pattern UNSAFE = Pattern.compile(
            "(?iu)密码|密钥|口令|验证码|身份证|护照|银行卡|手机号|住址|病历|"
            + "password|secret|(?:access|api)[ _-]?(?:key|token)|bearer|(?:https?|jdbc)://|"
            + "[a-z0-9+_.-]+@[a-z0-9.-]+\\.[a-z]+|\\d{6,}|[a-z0-9_-]{24,}|"
            + "[?？]|如果|假设|建议我|是否|能否|有人说|我不确定|(?:助手|模型)(?:说|建议|认为|表示|推测|推断)|[“”\"\\x60]");
    private static final Pattern STATEMENT_END = Pattern.compile("[。；;]+");
    private static final Pattern CURRENT_OVERRIDE = Pattern.compile(
            "^(?:本次|这次|这回|本轮|这轮)(?:先|暂时|只|请|改|按|优先|采用|不要|不再)");
    private static final Pattern WORD = Pattern.compile("[\\p{IsHan}]+|[\\p{L}\\p{N}]+");
    private static final Pattern NORMALIZATION = Pattern.compile("[\\p{Z}\\s\\p{P}]+");
    private static final int MAX_SENTENCE_POINTS = 160;

    private AssistantMemoryLanguage() {}

    /** 只接受可定位的一段用户陈述。问题、转述、带凭据或敏感字段的陈述无需存入候选。 */
    static Draft extract(String question) {
        if (question.codePoints().count() > MAX_SENTENCE_POINTS || UNSAFE.matcher(question).find()
                || question.indexOf('\n') >= 0 || question.indexOf('\r') >= 0) return null;
        var match = DECLARATION.matcher(question.strip());
        if (!match.matches()) return null;
        String statement = match.group(3).strip();
        var end = STATEMENT_END.matcher(statement);
        if (end.find() && end.end() < statement.length()) return null;
        if (normalize(statement).codePoints().count() < 4) return null;
        var category = classify(match.group(1));
        String label = match.group(2);
        String body = label == null ? statement : label.strip() + "：" + statement;
        if (!safe(body)) return null;
        return new Draft(category, body, label == null ? null : normalize(label).getBytes(StandardCharsets.UTF_8));
    }

    static boolean privateDeclaration(String text) {
        return DECLARATION.matcher(text.strip().split("\\R", 2)[0]).matches();
    }

    static boolean safe(String text) {
        return text.codePoints().count() <= AssistantPersonalMemory.MAX_TEXT_POINTS && !UNSAFE.matcher(text).find();
    }

    private static MemoryCategory classify(String declaration) {
        if (declaration.contains("偏好") || declaration.contains("习惯")) return MemoryCategory.PREFERENCE;
        if (declaration.contains("决定") || declaration.contains("决策")) return MemoryCategory.DECISION;
        if (declaration.contains("要求") || declaration.contains("需求")) return MemoryCategory.TASK;
        return MemoryCategory.FACT;
    }

    /** 跨会话的直接更正按本次问题取证，避免把与明示陈述冲突的旧值带进检索窗口。 */
    static Set<String> recallTerms(String question) {
        String current = question.strip();
        if (DECLARATION.matcher(current).matches() || CURRENT_OVERRIDE.matcher(current).find()) return Set.of();
        return terms(question);
    }

    static Set<String> terms(String input) {
        var found = new LinkedHashSet<String>();
        var matcher = WORD.matcher(Normalizer.normalize(input, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT));
        while (matcher.find() && found.size() < 48) {
            String word = matcher.group();
            if (Character.UnicodeScript.of(word.codePointAt(0)) != Character.UnicodeScript.HAN) {
                if (word.length() >= 3) found.add(word);
                continue;
            }
            for (int index = 0; index + 2 < word.length() && found.size() < 48; index++) {
                found.add(word.substring(index, index + 3));
            }
        }
        return found;
    }

    static String normalize(String raw) {
        // 仅合并含义确定的等价表达，币种、营业日、状态和其他业务条件保留原差异。
        return NORMALIZATION.matcher(Normalizer.normalize(raw, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT))
                .replaceAll("").replace("翌日", "次日").replace("千克", "公斤");
    }

    /** 忘记标记只保留不可直接展示的摘要，且相同原文在不同的空间和账号中各自独立。 */
    static byte[] digest(Owner owner, String category, String body) {
        return sha256(owner.spaceId() + "\n" + owner.accountId() + "\n" + category + "\n" + normalize(body));
    }

    static byte[] sha256(String input) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException unsupported) {
            throw new IllegalStateException(unsupported);
        }
    }

    record Draft(MemoryCategory category, String body, byte[] topic) {}
}
