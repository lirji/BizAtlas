package bizatlas.v2.production.interfaces;

import java.io.IOException;

import bizatlas.contract.error.BusinessHttpStatus;

import bizatlas.draft.DraftContentRules;
import bizatlas.v2.production.application.DraftImages;
import bizatlas.v2.production.application.DraftReadStore;
import bizatlas.v2.production.application.DraftSaves;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/** 影子工作稿写入复用读取投影，未开启时不注册写路由。 */
@RestController
@ConditionalOnProperty(name = "bizatlas.production.draft-write-enabled", havingValue = "true")
class DraftSaveApi {
    private final DraftSaves saves;
    private final DraftImages images;
    private final ObjectMapper json;

    DraftSaveApi(DraftSaves saves, DraftImages images, ObjectMapper json) {
        this.saves = saves;
        this.images = images;
        this.json = json;
    }

    /** 以当前作者权限保存带修订号的草稿。 */
    @PutMapping(DraftReadApi.DETAIL)
    DraftReadApi.Draft save(@AuthenticationPrincipal Jwt caller, @RequestParam(required = false) String workspace,
                           @PathVariable String id, @RequestBody DraftSaves.Command command) {
        DraftReadApi.validateWorkspace(workspace);
        var result = saves.save(caller.getClaimAsString("iss"), caller.getSubject(), workspace, DraftReadApi.resourceId(id), command);
        return DraftReadApi.project(result, json);
    }

    /** 使用新素材标识上传 PNG。指定旧标识时，提交同一工作修订内的原子替换。 */
    @PutMapping(path = DraftReadApi.IMAGE, consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    DraftReadApi.Image upload(@AuthenticationPrincipal Jwt caller, @RequestParam(required = false) String workspace,
                              @PathVariable String id, @PathVariable String asset, @RequestParam long revision,
                              @RequestParam MultipartFile file, @RequestParam String caption, @RequestParam String alt,
                              @RequestParam String reuse, @RequestParam(required = false) String sourceUrl,
                              @RequestParam String permissionNote, @RequestParam(required = false) String replaces) throws IOException {
        DraftReadApi.validateWorkspace(workspace);
        var metadata = new DraftReadStore.Image(DraftReadApi.resourceId(asset), caption, alt, reuse, sourceUrl, permissionNote);
        return DraftReadApi.Image.from(images.attach(caller.getClaimAsString("iss"), caller.getSubject(), workspace,
                DraftReadApi.resourceId(id), revision, metadata, replaces == null ? null : DraftReadApi.resourceId(replaces), file.getBytes()));
    }

    @ExceptionHandler(DraftSaves.Rejected.class)
    ProblemDetail rejected(DraftSaves.Rejected failure) {
        return problem(failure.reason());
    }

    @ExceptionHandler(DraftContentRules.Invalid.class)
    ProblemDetail invalid(DraftContentRules.Invalid failure) {
        var response = problem(DraftSaves.Reason.CONTENT_INVALID);
        response.setProperty("validationKey", failure.key());
        return response;
    }

    @ExceptionHandler({DataAccessException.class, CannotCreateTransactionException.class, JacksonException.class, IOException.class})
    ProblemDetail unavailable() {
        return problem(DraftSaves.Reason.UNAVAILABLE);
    }

    private static ProblemDetail problem(DraftSaves.Reason reason) {
        var detail = ProblemDetail.forStatus(BusinessHttpStatus.resolve(reason));
        detail.setProperty("code", reason.code());
        return detail;
    }
}
