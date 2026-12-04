package bizatlas.v2.production.interfaces;

import java.util.List;
import java.util.UUID;

import bizatlas.draft.DraftContent;
import bizatlas.v2.production.application.DraftCaller;
import bizatlas.v2.production.application.DraftReadStore;
import bizatlas.v2.production.application.DraftReads;
import jakarta.servlet.DispatcherType;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 对照 V1 编辑端读契约，草稿内容及图片均走独立生产读用例。 */
@RestController
class DraftReadApi {
    private static final String ROOT = "/api/v2/production/drafts";
    private static final String CATALOG = "/api/v2/production/draft-catalog";
    static final String DETAIL = ROOT + "/{id}";
    static final String IMAGE = DETAIL + "/images/{asset}";
    private final DraftReads reads;
    private final ObjectMapper json;

    DraftReadApi(DraftReads reads, ObjectMapper json) {
        this.reads = reads;
        this.json = json;
    }

    /** 仅返回当前发行可用于草稿编辑的专题及领域，避免把整个目录交给编辑器。 */
    @GetMapping(CATALOG)
    ResponseEntity<List<Topic>> catalog(@AuthenticationPrincipal Jwt caller, @RequestParam(required = false) String workspace) {
        validateWorkspace(workspace);
        var catalog = json.readTree(require(reads.catalog(identity(caller), workspace)));
        var topics = catalog.path("topics").properties().stream().map(topic -> new Topic(topic.getKey(),
                title(topic.getValue()), topic.getValue().path("domains").properties().stream()
                        .map(domain -> new Domain(domain.getKey(), title(domain.getValue()))).toList())).toList();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(topics);
    }

    private static String title(JsonNode node) {
        return node.path("title").asText();
    }

    /** 以原始签发者和主体读取自己的草稿列表。 */
    @GetMapping(ROOT)
    Listing list(@AuthenticationPrincipal Jwt caller, @RequestParam(required = false) String workspace) {
        validateWorkspace(workspace);
        var found = require(reads.list(identity(caller), workspace));
        return new Listing(found.workspace(), found.drafts().stream().map(draft -> project(draft, json)).toList());
    }

    /** 返回已存工作版正文、基准和许可登记。 */
    @GetMapping(DETAIL)
    Draft detail(@AuthenticationPrincipal Jwt caller, @RequestParam(required = false) String workspace, @PathVariable String id) {
        validateWorkspace(workspace);
        return project(require(reads.detail(identity(caller), workspace, resourceId(id))), json);
    }

    /** 返回原稿字节，避免共享缓存保留受限草稿。 */
    @GetMapping(value = IMAGE, produces = MediaType.IMAGE_PNG_VALUE)
    ResponseEntity<byte[]> image(@AuthenticationPrincipal Jwt caller, @RequestParam(required = false) String workspace,
                                 @PathVariable String id, @PathVariable String asset) {
        validateWorkspace(workspace);
        var png = require(reads.image(identity(caller), workspace, resourceId(id), resourceId(asset)));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.IMAGE_PNG).body(png.bytes());
    }

    static DraftCaller identity(Jwt caller) {
        return new DraftCaller(caller.getClaimAsString("iss"), caller.getSubject(), caller.getTokenValue());
    }

    static Draft project(DraftReads.Detail detail, ObjectMapper json) {
        var draft = detail.draft();
        // 旧草稿可能早于结构化块字段，维持旧接口以 null 回传的语义。
        var payload = json.readValue(draft.payload(), DraftContent.class);
        if (payload == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        }
        var base = draft.base();
        var images = detail.images().stream().map(Image::from).toList();
        return new Draft(draft.id(), draft.revision(), base, payload, images);
    }

    static String resourceId(String raw) {
        try {
            String canonical = UUID.fromString(raw).toString();
            if (canonical.equals(raw)) {
                return canonical;
            }
        } catch (IllegalArgumentException invalid) {
            // UUID 的缩略写法也不进入业务存储查询。
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
    }

    static void validateWorkspace(String workspace) {
        if (workspace != null && (workspace.isBlank() || workspace.length() > 191)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
    }

    private static <T> T require(DraftReads.Read<T> read) {
        return switch (read.decision()) {
            case FOUND -> read.value();
            case MISSING -> throw new ResponseStatusException(HttpStatus.NOT_FOUND);
            case FORBIDDEN -> throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            case UNAVAILABLE -> throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        };
    }

    @ExceptionHandler({DataAccessException.class, CannotCreateTransactionException.class, JacksonException.class})
    ResponseEntity<Void> unavailable() {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
    }

    record Draft(String id, long revision, DraftReadStore.Base base, DraftContent content, List<Image> images) {}
    record Listing(String workspace, List<Draft> items) {}
    record Topic(String key, String title, List<Domain> domains) {}
    record Domain(String code, String title) {}
    record Image(String id, String caption, String alt, String reuse, String sourceUrl, String permissionNote) {
        static Image from(DraftReadStore.Image row) {
            return new Image(row.id(), row.caption(), row.alt(), row.reuse(), row.sourceUrl(), row.permissionNote());
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class Security {
        @Bean
        SecurityFilterChain productionSecurity(HttpSecurity http,
                @Value("${bizatlas.production.draft-write-enabled:false}") boolean writeEnabled) throws Exception {
            return http.csrf(csrf -> csrf.disable())
                    .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                    .authorizeHttpRequests(request -> {
                        if (writeEnabled) {
                            request.requestMatchers(HttpMethod.PUT, DETAIL, IMAGE).hasAuthority("SCOPE_production.draft.write");
                            String revision = DraftImportApi.ROOT + DraftImportApi.REVISION;
                            request.requestMatchers(HttpMethod.POST, DraftImportApi.ROOT, revision + DraftImportApi.COMMIT,
                                            revision + DraftImportApi.RESUME).hasAuthority("SCOPE_production.draft.write")
                                    .requestMatchers(HttpMethod.GET, revision, revision + DraftImportApi.EXPORT)
                                            .hasAuthority("SCOPE_production.draft.write");
                            var tasks = ContentTaskApi.ROOT;
                            request.requestMatchers(HttpMethod.GET, tasks, tasks + ContentTaskApi.CATALOG,
                                            tasks + ContentTaskApi.TASK, tasks + ContentTaskApi.BATCH,
                                            tasks + ContentTaskApi.SOURCE)
                                            .hasAuthority("SCOPE_production.draft.write")
                                    .requestMatchers(HttpMethod.PUT, tasks + ContentTaskApi.TASK).hasAuthority("SCOPE_production.draft.write")
                                    .requestMatchers(HttpMethod.POST, tasks, tasks + ContentTaskApi.BATCHES, tasks + ContentTaskApi.START,
                                            tasks + ContentTaskApi.DRAFT, tasks + ContentTaskApi.COMPLETE,
                                            tasks + ContentTaskApi.GENERATE).hasAuthority("SCOPE_production.draft.write");
                        }
                        request
                            .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                            .requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/readiness").permitAll()
                            .requestMatchers(HttpMethod.GET, "/internal/v2/openapi").hasAuthority("SCOPE_openapi.read")
                            .requestMatchers(HttpMethod.GET, ROOT, CATALOG, DETAIL, IMAGE).hasAuthority("SCOPE_production.draft.read")
                            .anyRequest().denyAll();
                    })
                    .oauth2ResourceServer(server -> server.jwt(Customizer.withDefaults()))
                    .build();
        }
    }
}
