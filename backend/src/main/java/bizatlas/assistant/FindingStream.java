package bizatlas.assistant;

import java.util.function.Consumer;
import java.util.regex.Pattern;

/** 只提取 findings 数组中已闭合的对象，字符串内的引号、括号或转义均不改变边界。 */
final class FindingStream {
    private static final Pattern ARRAY = Pattern.compile("\\A\\s*\\{\\s*\"findings\"\\s*:\\s*\\[");
    private final StringBuilder input = new StringBuilder();
    private int next;
    private int begin = -1;
    private int depth;
    private boolean started;
    private boolean closed;
    private boolean quoted;
    private boolean escaped;

    void append(String fragment, Consumer<String> emit) {
        if (closed) return;
        input.append(fragment);
        if (!started) {
            var match = ARRAY.matcher(input);
            if (!match.find()) return;
            next = match.end();
            started = true;
        }
        while (next < input.length()) {
            int index = next++;
            char c = input.charAt(index);
            if (quoted) {
                if (escaped) escaped = false;
                else if (c == '\\') escaped = true;
                else if (c == '"') quoted = false;
                continue;
            }
            if (c == '"') quoted = true;
            else if (c == '{') {
                if (depth++ == 0) begin = index;
            } else if (c == '}') {
                if (depth == 0) {
                    closed = true;
                    break;
                }
                if (--depth == 0) emit.accept(input.substring(begin, next));
            } else if (c == ']' && depth == 0) {
                closed = true;
                break;
            }
        }
    }
}
