package bizatlas.v2.authority.application;

import java.text.Normalizer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import bizatlas.v2.authority.domain.ExactKnowledge;
import bizatlas.v2.contracts.SearchFacets;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 使用同一冻结发行的系统名和研究包补充候选，候选随后进入原精确会员和分面校验。 */
@Component
final class StructuredSearchCandidates {
    private static final int MAX_MODULES_PER_QUERY = 2;
    private static final Duration DIRECTORY_TTL = Duration.ofSeconds(30);
    private static final Pattern TITLE_ACRONYM = Pattern.compile("^([A-Z][A-Z0-9]{2,9})(?=\\s)");
    private final PublicationReadStore publications;
    private final SystemPackStore packs;
    private final RegisteredResearchPacks registry;
    private final ObjectMapper json;
    private final Cache<Revision, List<Module>> directories = Caffeine.newBuilder().maximumSize(8)
            .expireAfterWrite(DIRECTORY_TTL).build();

    StructuredSearchCandidates(PublicationReadStore publications, SystemPackStore packs,
                               RegisteredResearchPacks registry, ObjectMapper json) {
        this.publications = publications;
        this.packs = packs;
        this.registry = registry;
        this.json = json;
    }

    /** 精确目录名称用于识别系统意图。前缀仅占固定位置，给正文搜索保留排序和翻页空间。 */
    List<ExactKnowledge> find(long sequence, long epoch, String topic, String query) {
        String phrase = normalize(query);
        var scoped = directories.get(new Revision(sequence, epoch), this::directory).stream()
                .filter(module -> topic == null || topic.equals(module.topic()))
                .toList();
        // 同一发行中只有唯一归属的目录简称才能提升召回。重名时继续以全名或精确目录键判断。
        var aliases = scoped.stream().map(Module::acronym).filter(Objects::nonNull)
                .collect(Collectors.groupingBy(Function.identity(), Collectors.counting()));
        var modules = scoped.stream()
                .filter(module -> containsName(phrase, module.key()) || containsName(phrase, module.name())
                        || module.acronym() != null && aliases.get(module.acronym()) == 1 && containsName(phrase, module.acronym()))
                .sorted(Comparator.comparingInt((Module module) -> module.name().length()).reversed()
                        .thenComparing(Module::key))
                .limit(MAX_MODULES_PER_QUERY).toList();
        if (modules.isEmpty()) return List.of();
        var release = modules.stream().anyMatch(module -> module.pack() != null) ? packs.referenceRelease(sequence) : null;
        var candidates = new ArrayList<List<String>>(modules.size());
        for (var module : modules) {
            var result = new LinkedHashSet<String>();
            if (release != null && module.pack() != null) {
                var issues = EnumSet.noneOf(SystemPacks.Issue.class);
                var members = registry.resolve(release, module.pack(), List.of(), issues);
                // 研究包不可用时仍可召回冻结模块的直接知识。包标题、声明及下载许可不进入搜索回执。
                if (issues.isEmpty()) result.addAll(members.required());
                result.addAll(module.references());
                if (issues.isEmpty()) result.addAll(members.cards());
            } else {
                result.addAll(module.references());
            }
            candidates.add(List.copyOf(result));
        }
        return balancedPrefix(candidates).stream().map(value -> ExactKnowledge.parseReference(sequence, value)).toList();
    }

    /** 系统对照保留每个系统的优先成员。共同成员只占一个槽位，空余位置交给后续成员。 */
    static List<String> balancedPrefix(List<List<String>> candidates) {
        var result = new LinkedHashSet<String>();
        int depth = candidates.stream().mapToInt(List::size).max().orElse(0);
        for (int rank = 0; rank < depth && result.size() < SearchFacets.STRUCTURED_LIMIT; rank++) {
            for (var module : candidates) {
                if (rank < module.size()) result.add(module.get(rank));
                if (result.size() == SearchFacets.STRUCTURED_LIMIT) break;
            }
        }
        return List.copyOf(result);
    }

    private List<Module> directory(Revision revision) {
        var source = publications.catalog(revision.sequence());
        if (source == null) return List.of();
        return json.readTree(source).path("topics").properties().stream().flatMap(topic ->
            topic.getValue().path("moduleGroups").valueStream().flatMap(group -> group.path("modules").valueStream())
                .flatMap(node -> {
                    String key = node.path("key").asString("");
                    String sourceTitle = node.path("title").asString("");
                    String title = normalize(sourceTitle);
                    var abbreviation = TITLE_ACRONYM.matcher(Normalizer.normalize(sourceTitle.strip(), Normalizer.Form.NFKC));
                    String acronym = abbreviation.find() ? normalize(abbreviation.group(1)) : null;
                    var refs = node.path("refs").valueStream().map(JsonNode::stringValue).filter(Objects::nonNull).toList();
                    return key.isEmpty() || title.isEmpty() || refs.isEmpty() ? Stream.empty()
                            : Stream.of(new Module(topic.getKey(), key, title, acronym, node.path("researchPack").stringValue(null), refs));
                })).toList();
    }

    static boolean containsName(String phrase, String name) {
        if (name.codePointCount(0, name.length()) < 3) return false;
        int start = phrase.indexOf(name);
        while (start >= 0) {
            int end = start + name.length();
            // 中文自然问法通常无空格。拉丁字符和稳定标识必须在词界内，避免把子串当系统名称。
            boolean left = start == 0 || !asciiWord(name.charAt(0)) || !asciiWord(phrase.charAt(start - 1));
            boolean right = end == phrase.length() || !asciiWord(name.charAt(name.length() - 1)) || !asciiWord(phrase.charAt(end));
            if (left && right) return true;
            start = phrase.indexOf(name, end);
        }
        return false;
    }

    private static boolean asciiWord(char value) {
        return value >= 'a' && value <= 'z' || value >= '0' && value <= '9' || value == '-' || value == '.';
    }

    private static String normalize(String value) {
        return Normalizer.normalize(value.strip(), Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
    }

    private record Revision(long sequence, long epoch) {}
    private record Module(String topic, String key, String name, String acronym, String pack, List<String> references) {}
}
