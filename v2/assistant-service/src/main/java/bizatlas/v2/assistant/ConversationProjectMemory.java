package bizatlas.v2.assistant;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.text.Normalizer;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

import bizatlas.contract.error.ValidationException;
import bizatlas.v2.assistant.ConversationBusinessTools.ProjectInput;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 仅对明确续作询问查询 Planning 的本人列表，选择后仍由精确项目修订的原读取路径决定是否可用。 */
final class ConversationProjectMemory {
    private static final Pattern CONTINUE = Pattern.compile(
            "^(?:请)?(?:继续|接着|延续|续办)(?:上次|此前|之前)?(?:设计|规划|建设|处理|推进|做|完善)\\s*(.*)$");
    private static final Pattern CONTINUATION_PREFIX = Pattern.compile("^(?:(?:上次|此前|之前|原先)的?|已有的?)\\s*");
    private static final Pattern QUOTED_TITLE = Pattern.compile("“([^”]+)”|《([^》]+)》|「([^」]+)」|\"([^\"]+)\"");
    private static final Pattern TITLE_EXCLUSION = Pattern.compile("替代|以外|之外|不考虑|不涉及|不是|排除|另一个|还是|或者");
    private static final Pattern KEY = Pattern.compile("[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}");
    private static final Pattern SEPARATORS = Pattern.compile("[\\p{Z}\\s\\p{P}]+");
    private static final Duration LIST_TIMEOUT = Duration.ofSeconds(5);
    private static final int LIST_BODY_BYTES = 64 * 1024;
    private static final int MIN_TITLE_LENGTH = 3;
    private static final int MAX_TITLE_LENGTH = 120;
    private static final int MAX_OPTIONS = 5;
    /** Planning 本人项目目录当前固定返回前 50 项，满页时不能证明唯一。 */
    private static final int PLANNING_PAGE_LIMIT = 50;
    private static final ObjectMapper JSON = new ObjectMapper();

    private ConversationProjectMemory() {}

    static boolean requested(String question) {
        return CONTINUE.matcher(question.strip()).matches();
    }

    /**
     * 只有一条完整项目标题命中时自动引用当前精确修订。其他情况只列出可选项，
     * 防止同名项目、旧发行或不相关的新项目被自动接到当前会话。
     */
    static Discovery identify(long sequence, String question, String token, HttpClient client) throws InterruptedException {
        var page = projects(sequence, token, client);
        return select(question, page.options(), page.complete());
    }

    static Discovery select(String question, List<Option> options, boolean complete) {
        String query = normalize(question);
        var matching = options.stream().filter(option -> {
            String title = normalize(option.title());
            return title.codePointCount(0, title.length()) >= MIN_TITLE_LENGTH && query.contains(title);
        }).toList();
        String exactTitle = explicitTitle(question);
        var exact = matching.stream().filter(option -> normalize(option.title()).equals(exactTitle)).toList();
        if (complete && exact.size() == 1) {
            var found = exact.getFirst();
            return new Discovery(new ProjectInput(found.key(), found.revision()), List.of());
        }
        return new Discovery(null, (matching.isEmpty() ? options : matching).stream().limit(MAX_OPTIONS).toList());
    }

    private static String explicitTitle(String question) {
        var continuation = CONTINUE.matcher(question.strip());
        if (!continuation.matches()) return "";
        String after = CONTINUATION_PREFIX.matcher(continuation.group(1)).replaceFirst("");
        var quoted = QUOTED_TITLE.matcher(after);
        if (!quoted.lookingAt()) return normalize(after);
        String tail = after.substring(quoted.end()).strip();
        if (!tail.isEmpty() && (!tail.startsWith("的") || TITLE_EXCLUSION.matcher(tail).find())) return "";
        String title = "";
        for (int group = 1; group <= quoted.groupCount(); group++) {
            if (quoted.group(group) != null) title = normalize(quoted.group(group));
        }
        return quoted.find() ? "" : title;
    }

    /** 历史只保留仍可见的同版同名选项。Planning 不可用时不披露项目标题。 */
    static List<Option> visibleOptions(long sequence, JsonNode previous, String token, HttpClient client) throws InterruptedException {
        var current = projects(sequence, token, client).options();
        return previous.valueStream().limit(MAX_OPTIONS).map(item -> option(item, sequence, "revision"))
                .filter(Objects::nonNull).filter(current::contains).toList();
    }

    private static Page projects(long sequence, String token, HttpClient client) throws InterruptedException {
        var target = ReferenceAssistant.localOrigin("BIZATLAS_V2_PLANNING_ORIGIN", "http://127.0.0.1:18822")
                .resolve("/api/v2/planning/projects");
        var request = HttpRequest.newBuilder(target).timeout(LIST_TIMEOUT).header("Authorization", "Bearer " + token).GET().build();
        try {
            var response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (var body = response.body()) {
                if (response.statusCode() != 200) return Page.unavailable();
                var payload = JSON.readTree(ReferenceAssistant.boundedUtf8(body, LIST_BODY_BYTES));
                if (payload == null || !payload.isArray()) return Page.unavailable();
                var projects = new LinkedHashMap<String, Option>();
                for (var item : payload) {
                    var option = option(item, sequence, "latestRevision");
                    if (option == null) continue;
                    if (projects.putIfAbsent(option.key(), option) != null) return Page.unavailable();
                }
                return new Page(List.copyOf(projects.values()), payload.size() < PLANNING_PAGE_LIMIT);
            }
        } catch (IOException | JacksonException | ValidationException unavailable) {
            return Page.unavailable();
        }
    }

    private static Option option(JsonNode item, long sequence, String revisionField) {
        String key = item.path("key").asText("");
        String title = item.path("title").asText("").strip();
        var revision = item.path(revisionField);
        var release = item.path("release");
        if (!KEY.matcher(key).matches() || title.isEmpty() || title.codePointCount(0, title.length()) > MAX_TITLE_LENGTH
                || !release.isIntegralNumber() || !release.canConvertToLong() || release.asLong() != sequence
                || !revision.isIntegralNumber() || !revision.canConvertToInt() || revision.asInt() < 1) return null;
        return new Option(key, title, sequence, revision.asInt());
    }

    private static String normalize(String value) {
        return SEPARATORS.matcher(Normalizer.normalize(value, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT)).replaceAll("");
    }

    record Option(String key, String title, long release, int revision) {}
    record Discovery(ProjectInput input, List<Option> options) {}
    private record Page(List<Option> options, boolean complete) {
        static Page unavailable() { return new Page(List.of(), false); }
    }
}
