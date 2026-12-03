package bizatlas.v2.production.interfaces;

import java.io.IOException;

import bizatlas.contract.error.BusinessException;
import bizatlas.contract.error.BusinessHttpStatus;
import bizatlas.v2.production.application.DraftImports;
import bizatlas.v2.production.application.DraftImports.Receipt;
import bizatlas.v2.production.application.DraftSaves;
import bizatlas.v2.production.application.ImportErrorCode;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.core.JacksonException;

/** 管理端上传、确认、恢复及导出同一份授权回执。 */
@RestController
@ConditionalOnProperty(name = "bizatlas.production.draft-write-enabled", havingValue = "true")
@RequestMapping(DraftImportApi.ROOT)
class DraftImportApi {
    static final String ROOT = "/api/v2/production/imports";
    static final String REVISION = "/{batchId}/revisions/{revision}";
    static final String COMMIT = "/commit";
    static final String RESUME = "/resume";
    static final String EXPORT = "/export";
    private static final String COMMAND_KEY = "Idempotency-Key";

    private final DraftImports imports;

    DraftImportApi(DraftImports imports) {
        this.imports = imports;
    }

    /** 保存不可变交换原件，返回可选卡片与逐项错误。 */
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    ResponseEntity<Receipt> preview(@AuthenticationPrincipal Jwt caller, @RequestParam(required = false) String workspace,
                                    @RequestHeader(COMMAND_KEY) String key, @RequestParam MultipartFile file) throws IOException {
        DraftReadApi.validateWorkspace(workspace);
        return accepted(imports.preview(DraftReadApi.identity(caller), workspace, key, file.getBytes()));
    }

    /** 页面刷新及恢复均可读取同一批次修订，不依赖上传终端。 */
    @GetMapping(REVISION)
    ResponseEntity<Receipt> read(@AuthenticationPrincipal Jwt caller, @RequestParam(required = false) String workspace,
                                 @PathVariable String batchId, @PathVariable long revision) {
        DraftReadApi.validateWorkspace(workspace);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(imports.read(DraftReadApi.identity(caller), workspace, batchId, revision));
    }

    /** 只确认该预览允许导入的集合，重发同一集合返回已保存的回执。 */
    @PostMapping(REVISION + COMMIT)
    ResponseEntity<Receipt> commit(@AuthenticationPrincipal Jwt caller, @RequestParam(required = false) String workspace,
                                   @PathVariable String batchId, @PathVariable long revision,
                                   @RequestHeader(HttpHeaders.IF_MATCH) String etag, @RequestHeader(COMMAND_KEY) String key,
                                   @RequestBody DraftImports.Commit request) {
        DraftReadApi.validateWorkspace(workspace);
        return accepted(imports.commit(DraftReadApi.identity(caller), workspace, batchId, revision, etag, key, request));
    }

    /** 用服务端保存的选集继续处理，客户端不能在恢复时替换计划。 */
    @PostMapping(REVISION + RESUME)
    ResponseEntity<Receipt> resume(@AuthenticationPrincipal Jwt caller, @RequestParam(required = false) String workspace,
                                   @PathVariable String batchId, @PathVariable long revision) {
        DraftReadApi.validateWorkspace(workspace);
        return accepted(imports.resume(DraftReadApi.identity(caller), workspace, batchId, revision));
    }

    /** 下载与屏幕相同的安全回执，不导出上传原文或其他作者信息。 */
    @GetMapping(REVISION + EXPORT)
    ResponseEntity<Receipt> export(@AuthenticationPrincipal Jwt caller, @RequestParam(required = false) String workspace,
                                  @PathVariable String batchId, @PathVariable long revision) {
        DraftReadApi.validateWorkspace(workspace);
        var receipt = imports.read(DraftReadApi.identity(caller), workspace, batchId, revision);
        var filename = receipt.batchId() + "-r" + receipt.revision() + ".json";
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(filename).build().toString())
                .body(receipt);
    }

    @ExceptionHandler(BusinessException.class)
    ResponseEntity<ProblemDetail> rejected(BusinessException failure) {
        if (failure.error() instanceof ImportErrorCode reason) return problem(reason);
        if (failure.error() == DraftSaves.Reason.FORBIDDEN) return problem(ImportErrorCode.FORBIDDEN);
        return problem(ImportErrorCode.UNAVAILABLE);
    }

    @ExceptionHandler({DataAccessException.class, TransactionException.class, JacksonException.class, IOException.class})
    ResponseEntity<ProblemDetail> unavailable() {
        return problem(ImportErrorCode.UNAVAILABLE);
    }

    private static ResponseEntity<Receipt> accepted(Receipt receipt) {
        return ResponseEntity.status(HttpStatus.ACCEPTED).cacheControl(CacheControl.noStore()).body(receipt);
    }

    private static ResponseEntity<ProblemDetail> problem(ImportErrorCode reason) {
        var status = BusinessHttpStatus.resolve(reason);
        var detail = ProblemDetail.forStatusAndDetail(HttpStatus.valueOf(status), reason.message());
        detail.setProperty("code", reason.code());
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(detail);
    }
}
