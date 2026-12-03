package bizatlas.knowledge;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.*;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import bizatlas.common.ApiError;
import bizatlas.knowledge.AtlasRead.View;

import static bizatlas.common.JsonFields.fields;
import static bizatlas.common.RequestIds.requireResourceUuid;
import static bizatlas.common.Rows.number;
import static bizatlas.common.Rows.row;
import static bizatlas.common.Rows.string;
import static bizatlas.knowledge.AtlasRead.*;

/** 对外读取统一入口。控制器只选定读取视图与响应形状。 */
@RestController
@RequestMapping("/api/v1")
class KnowledgeApi {
    private final AtlasRead read;
    private final ExploreRead explore;
    private final KnowledgeProjection projection;

    KnowledgeApi(AtlasRead read, ExploreRead explore, KnowledgeProjection projection) {
        this.read = read;
        this.explore = explore;
        this.projection = projection;
    }

    @GetMapping("/home")
    Object home(Authentication user, HttpServletRequest request) {
        return read.open(user.getName(), request, explore::home);
    }

    @GetMapping("/search")
    Object search(Authentication user, HttpServletRequest request) {
        return read.open(user.getName(), request, explore::search);
    }

    @GetMapping("/maps/{key}")
    Object map(Authentication user, HttpServletRequest request, @PathVariable String key) {
        return read.open(user.getName(), request, view -> explore.map(view, key));
    }

    @GetMapping("/domains")
    Object domains(Authentication user, HttpServletRequest request) {
        return read.open(user.getName(), request, view -> page(view.page(explore.domains(view))));
    }

    @GetMapping("/domains/{code}")
    Object domain(Authentication user, HttpServletRequest request, @PathVariable String code) {
        return read.open(user.getName(), request, view -> explore.domain(view, code));
    }

    @GetMapping("/terms")
    Object terms(Authentication user, HttpServletRequest request) {
        return read.open(user.getName(), request, view -> page(view.page(explore.terms(view))));
    }

    @GetMapping("/terms/{code}")
    Object term(Authentication user, HttpServletRequest request, @PathVariable String code) {
        return read.open(user.getName(), request, view -> explore.term(view, code));
    }

    /** 当前发行使用当前指针并返回实际发行序号。 */
    @GetMapping("/knowledge/{id}")
    Object current(Authentication user, HttpServletRequest request, @PathVariable String id) {
        return read.open(user.getName(), request, view -> projection.detail(view, view.card(cardId(id), null)));
    }

    /** 精确读只使用选定发行，不会悄悄回退到另一清单。 */
    @GetMapping("/knowledge/{id}/versions/{version}")
    Object knowledgeVersion(Authentication user, HttpServletRequest request, @PathVariable String id, @PathVariable String version) {
        return read.open(user.getName(), request, view -> projection.detail(view, view.card(cardId(id), version(version))));
    }

    /** 原创图沿用精确卡片与发行的读取门禁，避免独立静态地址绕开可读范围或撤回。 */
    @GetMapping("/knowledge/{id}/versions/{version}/illustration")
    ResponseEntity<byte[]> illustration(Authentication user, HttpServletRequest request, @PathVariable String id, @PathVariable String version) {
        return read.open(user.getName(), request, view -> {
            var card = view.card(cardId(id), version(version));
            String asset = view.reading(card).path("example").path("illustration").path("assetId").asText();
            if (!asset.matches("[a-z][a-z0-9-]{1,60}-v[1-9][0-9]{0,3}")) throw ApiError.missing();
            var image = new ClassPathResource("seed/illustrations/" + asset + ".png");
            if (!image.exists()) throw ApiError.missing();
            try {
                return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                        .contentType(MediaType.IMAGE_PNG).body(image.getContentAsByteArray());
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        });
    }

    /** 网页插图按精确知识、发行和用途授权，历史撤回时一并停止披露。 */
    @GetMapping(value = "/knowledge/{id}/versions/{version}/images/{asset}", produces = MediaType.IMAGE_PNG_VALUE)
    ResponseEntity<byte[]> authoredImage(Authentication user, HttpServletRequest request, @PathVariable String id,
                                        @PathVariable String version, @PathVariable String asset) {
        return read.open(user.getName(), request, view -> {
            var card = view.card(cardId(id), version(version));
            var image = view.publishedImage(number(card, "vid"), requireResourceUuid(asset));
            if (image == null) throw ApiError.missing();
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.IMAGE_PNG)
                    .body(image);
        });
    }

    @GetMapping("/knowledge/{id}/versions")
    Object versions(Authentication user, HttpServletRequest request, @PathVariable String id) {
        return read.open(user.getName(), request, view -> {
            var history = view.history(cardId(id));
            if (history.isEmpty()) throw ApiError.missing();
            var items = history.stream().map(h -> row("ref", new Ref(view.space.key(), id, number(h, "version")),
                    "state", KnowledgeLifecycle.WITHDRAWN.matches(h.get("lifecycle")) ? "WITHDRAWN" : "AVAILABLE", "channels", List.of(view.channel.code()),
                    "release", new Context(view.space.key(), view.channel.code(), number(h, "sequence"), "PINNED",
                            string(h, "taxonomyVersion")))).toList();
            return page(view.page(items));
        });
    }

    @GetMapping("/knowledge/{id}/versions/{version}/relations")
    Object relations(Authentication user, HttpServletRequest request, @PathVariable String id, @PathVariable String version) {
        return read.open(user.getName(), request, view -> {
            var card = view.card(cardId(id), version(version));
            String direction = Objects.requireNonNullElse(request.getParameter("direction"), "BOTH");
            String depth = Objects.requireNonNullElse(request.getParameter("depth"), "1");
            if (!Set.of("IN", "OUT", "BOTH").contains(direction) || !Set.of("1", "2", "3").contains(depth)) throw ApiError.invalid(KnowledgeErrorCode.INVALID_RELATION_QUERY);
            var type = request.getParameterValues("type");
            var result = view.page(projection.adjacent(view, card, direction, type == null ? Set.of() : new HashSet<>(Arrays.asList(type)), Integer.parseInt(depth)));
            return row("items", result.items(), "nextCursor", result.nextCursor(), "truncated", result.nextCursor() != null, "release", view.context);
        });
    }

    @GetMapping("/knowledge/{id}/versions/{version}/diff")
    Object compare(Authentication user, HttpServletRequest request, @PathVariable String id, @PathVariable String version,
                   @RequestParam String baseVersion, @RequestParam(required = false) String baseRelease) {
        return read.open(user.getName(), request, view -> {
            var current = view.card(cardId(id), version(version));
            long oldVersion = version(baseVersion);
            var base = view.history(id).stream().filter(r -> number(r, "version") == oldVersion)
                    .filter(r -> baseRelease == null || number(r, "sequence") == version(baseRelease))
                    .filter(r -> !KnowledgeLifecycle.WITHDRAWN.matches(r.get("lifecycle"))).findFirst().orElseThrow(ApiError::missing);
            var old = readCardForDiff(view, id, oldVersion, base);
            var newer = read.node(current.get("body"));
            var older = read.node(old.get("body"));
            var keys = new TreeSet<String>();
            fields(newer).forEach(field -> keys.add(field.getKey()));
            fields(older).forEach(field -> keys.add(field.getKey()));
            var changes = new ArrayList<Map<String, Object>>();
            for (String key : keys) {
                if (Objects.equals(older.get(key), newer.get(key))) continue;
                changes.add(row("path", "/body/" + key.replace("~", "~0").replace("/", "~1"),
                        "kind", !older.has(key) ? "ADDED" : !newer.has(key) ? "REMOVED" : "MODIFIED",
                        "before", older.get(key), "after", newer.get(key)));
            }
            return row("ref", view.ref(current), "base", view.ref(old), "changes", changes, "release", view.context,
                    "baseRelease", new Context(view.space.key(), view.channel.code(), number(base, "sequence"), "PINNED", string(base, "taxonomyVersion")));
        });
    }

    private Map<String, Object> readCardForDiff(View view, String id, long version, Map<String, Object> base) {
        var wrapper = new jakarta.servlet.http.HttpServletRequestWrapper(view.request) {
            @Override public String getParameter(String name) {
                return "release".equals(name) ? base.get("sequence").toString() : super.getParameter(name);
            }
        };
        return read.open(view.user, wrapper, pinned -> pinned.card(id, version));
    }

    private <T> Map<String, Object> page(Page<T> page) { return row("items", page.items(), "nextCursor", page.nextCursor()); }
}
