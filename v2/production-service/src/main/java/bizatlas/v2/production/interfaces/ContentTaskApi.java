package bizatlas.v2.production.interfaces;

import java.util.List;

import bizatlas.contract.error.BusinessException;
import bizatlas.contract.error.BusinessHttpStatus;
import bizatlas.v2.production.application.ContentTaskErrorCode;
import bizatlas.v2.production.application.ContentTaskAssistantSource.Pointer;
import bizatlas.v2.production.application.ContentTasks;
import bizatlas.v2.production.application.ContentTasks.Detail;
import bizatlas.v2.production.application.ContentTasks.Summary;
import bizatlas.v2.production.application.DraftCaller;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;

/** 建设任务从登记到精确发行验收都以当前责任人身份处理。 */
@RestController
@RequestMapping(ContentTaskApi.ROOT)
@ConditionalOnProperty(name = "bizatlas.production.draft-write-enabled", havingValue = "true")
class ContentTaskApi {
    static final String ROOT = "/api/v2/production/content-tasks";
    static final String TASK = "/{id:[0-9]+}";
    static final String BATCHES = "/batches";
    static final String BATCH = BATCHES + "/{batch}";
    static final String START = TASK + "/start";
    static final String DRAFT = TASK + "/draft";
    static final String COMPLETE = TASK + "/complete";
    static final String GENERATE = TASK + "/generate";
    static final String SOURCE = "/assistant-source";
    static final String CATALOG = "/catalog";
    private static final String COMMAND = "Idempotency-Key";
    private static final String EXTERNAL_MODEL_SCOPE = "SCOPE_assistant.model.external";
    private static final JwtGrantedAuthoritiesConverter AUTHORITIES = new JwtGrantedAuthoritiesConverter();
    private final ContentTasks tasks;

    ContentTaskApi(ContentTasks tasks) {
        this.tasks = tasks;
    }

    /** 回读本人任务，不按调用方传入的责任人查询。 */
    @GetMapping
    ResponseEntity<List<Summary>> list(@AuthenticationPrincipal Jwt caller, @RequestParam(required = false) String workspace) {
        DraftReadApi.validateWorkspace(workspace);
        return response(tasks.list(taskCaller(caller), workspace));
    }

    /** 工作台分类使用当前任务权限，返回可发起批次的专题和领域。 */
    @GetMapping(CATALOG)
    ResponseEntity<ContentTasks.TaskCatalog> catalog(@AuthenticationPrincipal Jwt caller,
                                                     @RequestParam(required = false) String workspace) {
        DraftReadApi.validateWorkspace(workspace);
        return response(tasks.catalog(taskCaller(caller), workspace));
    }

    /** 返回当前修订、操作历史及授权后仍可用的交付。 */
    @GetMapping(TASK)
    ResponseEntity<Detail> detail(@AuthenticationPrincipal Jwt caller, @RequestParam(required = false) String workspace,
                                  @PathVariable long id) {
        DraftReadApi.validateWorkspace(workspace);
        return response(tasks.detail(taskCaller(caller), workspace, id));
    }

    /** 展示原回合的已授权来源供作者核对，不接受客户端提供的来源正文。 */
    @GetMapping(SOURCE)
    ResponseEntity<ContentTasks.SourcePreview> source(@AuthenticationPrincipal Jwt caller, @RequestParam(required = false) String workspace,
                                                      @RequestParam String session, @RequestParam String turn, @RequestParam int finding) {
        DraftReadApi.validateWorkspace(workspace);
        return response(tasks.assistantSource(taskCaller(caller), workspace, new Pointer(session, turn, finding)));
    }

    /** 使用由调用者保留的稳定命令键登记任务。 */
    @PostMapping
    ResponseEntity<Detail> create(@AuthenticationPrincipal Jwt caller, @RequestParam(required = false) String workspace,
                                  @RequestHeader(COMMAND) String command, @RequestBody ContentTasks.Input input) {
        DraftReadApi.validateWorkspace(workspace);
        return response(tasks.create(taskCaller(caller), workspace, command, input));
    }

    @PostMapping(BATCHES)
    ResponseEntity<List<Summary>> createBatch(@AuthenticationPrincipal Jwt caller, @RequestParam(required = false) String workspace,
                                              @RequestHeader(COMMAND) String command, @RequestBody ContentTasks.Batch input) {
        DraftReadApi.validateWorkspace(workspace);
        return response(tasks.createBatch(taskCaller(caller), workspace, command, input));
    }

    @GetMapping(BATCH)
    ResponseEntity<List<Summary>> batch(@AuthenticationPrincipal Jwt caller, @RequestParam(required = false) String workspace,
                                        @PathVariable String batch) {
        DraftReadApi.validateWorkspace(workspace);
        return response(tasks.batch(taskCaller(caller), workspace, batch));
    }

    @PutMapping(TASK)
    ResponseEntity<Detail> edit(@AuthenticationPrincipal Jwt caller, @RequestParam(required = false) String workspace,
                                @PathVariable long id, @RequestHeader(COMMAND) String command, @RequestBody ContentTasks.Edit input) {
        DraftReadApi.validateWorkspace(workspace);
        return response(tasks.edit(taskCaller(caller), workspace, id, command, input));
    }

    @PostMapping(START)
    ResponseEntity<Detail> start(@AuthenticationPrincipal Jwt caller, @RequestParam(required = false) String workspace,
                                 @PathVariable long id, @RequestHeader(COMMAND) String command, @RequestBody ContentTasks.Revision input) {
        DraftReadApi.validateWorkspace(workspace);
        return response(tasks.start(taskCaller(caller), workspace, id, command, input));
    }

    @PostMapping(DRAFT)
    ResponseEntity<Detail> attach(@AuthenticationPrincipal Jwt caller, @RequestParam(required = false) String workspace,
                                  @PathVariable long id, @RequestHeader(COMMAND) String command, @RequestBody ContentTasks.Attach input) {
        DraftReadApi.validateWorkspace(workspace);
        return response(tasks.attach(taskCaller(caller), workspace, id, command, input));
    }

    @PostMapping(COMPLETE)
    ResponseEntity<Detail> complete(@AuthenticationPrincipal Jwt caller, @RequestParam(required = false) String workspace,
                                    @PathVariable long id, @RequestHeader(COMMAND) String command, @RequestBody ContentTasks.Complete input) {
        DraftReadApi.validateWorkspace(workspace);
        return response(tasks.complete(taskCaller(caller), workspace, id, command, input));
    }

    /** 授权材料只提交给本次 AI 起草，返回已持久保存的候选草稿引用。 */
    @PostMapping(GENERATE)
    ResponseEntity<Detail> generate(@AuthenticationPrincipal Jwt caller, @RequestParam(required = false) String workspace,
                                    @PathVariable long id, @RequestHeader(COMMAND) String command, @RequestBody ContentTasks.Generate input) {
        DraftReadApi.validateWorkspace(workspace);
        return response(tasks.generate(taskCaller(caller), workspace, id, command, input));
    }

    private static DraftCaller taskCaller(Jwt caller) {
        var identity = DraftReadApi.identity(caller);
        boolean external = AUTHORITIES.convert(caller).stream().anyMatch(authority -> EXTERNAL_MODEL_SCOPE.equals(authority.getAuthority()));
        return new DraftCaller(identity.issuer(), identity.subject(), identity.token(), external);
    }

    @ExceptionHandler(BusinessException.class)
    ResponseEntity<ProblemDetail> business(BusinessException failure) {
        if (failure.error() instanceof ContentTaskErrorCode reason) return problem(reason);
        var reason = switch (failure.error().category()) {
            case AUTHORIZATION -> ContentTaskErrorCode.FORBIDDEN;
            case NOT_FOUND -> ContentTaskErrorCode.MISSING;
            case CONFLICT -> ContentTaskErrorCode.CONFLICT;
            default -> ContentTaskErrorCode.UNAVAILABLE;
        };
        return problem(reason);
    }

    @ExceptionHandler({DataAccessException.class, TransactionException.class, JacksonException.class})
    ResponseEntity<ProblemDetail> unavailable() { return problem(ContentTaskErrorCode.UNAVAILABLE); }

    private static <T> ResponseEntity<T> response(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }

    private static ResponseEntity<ProblemDetail> problem(ContentTaskErrorCode error) {
        int status = BusinessHttpStatus.resolve(error);
        var detail = ProblemDetail.forStatusAndDetail(HttpStatus.valueOf(status), error.message());
        detail.setProperty("code", error.code());
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(detail);
    }
}
