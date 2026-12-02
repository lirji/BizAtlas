package bizatlas.projectcontext;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** 两版规划用相同的字段与选型形状校验，发行成员由各自授权业务查询确认。 */
public final class ProjectContextRules {
    private static final int MAX_SYSTEMS = 12;
    private static final Pattern CATALOG_KEY = Pattern.compile("[a-z][a-z0-9.-]{0,120}");

    private ProjectContextRules() {}

    /** 规范化必填目标、背景和互异的选型决定。 */
    public static ProjectContext checked(ProjectContext input) {
        if (input == null || input.systems() == null || input.systems().size() > MAX_SYSTEMS) {
            throw new Invalid(Reason.CONTEXT);
        }
        Set<String> ids = new HashSet<>();
        for (var choice : input.systems()) {
            if (choice == null || choice.decision() == null || !catalogKey(choice.topic())
                    || !catalogKey(choice.module()) || !ids.add(choice.module())) {
                throw new Invalid(Reason.CHOICE);
            }
        }
        return new ProjectContext(text(input.goal(), 1600, true), text(input.background(), 1600, false),
                text(input.industry(), 100, false), text(input.mode(), 100, false),
                text(input.terminal(), 100, false), text(input.role(), 100, false), List.copyOf(input.systems()));
    }

    /** 创建时兼容原项目名称的长度和空白规则。 */
    public static String title(String raw) {
        return text(raw, 240, true);
    }

    private static boolean catalogKey(String key) {
        return key != null && CATALOG_KEY.matcher(key).matches();
    }

    private static String text(String raw, int max, boolean required) {
        String value = raw == null ? "" : raw.strip();
        if ((required && value.isEmpty()) || value.length() > max) {
            throw new Invalid(Reason.TEXT);
        }
        return value;
    }

    public enum Reason { CONTEXT, CHOICE, TEXT }

    /** 校验原因由两版 API 各自映射并保持已存在的错误契约。 */
    public static final class Invalid extends RuntimeException {
        private final Reason reason;

        Invalid(Reason reason) {
            this.reason = reason;
        }

        /** 稳定的输入错误类型。 */
        public Reason reason() {
            return reason;
        }
    }
}
