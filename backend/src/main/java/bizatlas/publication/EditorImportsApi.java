package bizatlas.publication;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;

/** Markdown 和 JSON 共用批次预览、确认选集及恢复入口。 */
@RestController
@RequestMapping("/api/v1/manage/imports")
class EditorImportsApi {
    private static final String REVISION = "/{batchId}/revisions/{revision}";
    private final EditorImports imports;

    EditorImportsApi(EditorImports imports) { this.imports = imports; }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.ACCEPTED)
    EditorImports.Receipt preview(Authentication user, @RequestParam(required = false) String workspace,
                                  @RequestHeader("Idempotency-Key") String key, @RequestParam MultipartFile file) throws IOException {
        return imports.preview(user.getName(), workspace, key, file.getBytes());
    }

    @GetMapping(REVISION)
    EditorImports.Receipt read(Authentication user, @RequestParam(required = false) String workspace,
                               @PathVariable String batchId, @PathVariable long revision) {
        return imports.read(user.getName(), workspace, batchId, revision);
    }

    @PostMapping(REVISION + "/commit")
    @ResponseStatus(HttpStatus.ACCEPTED)
    EditorImports.Receipt commit(Authentication user, @RequestParam(required = false) String workspace, @PathVariable String batchId,
                                 @PathVariable long revision, @RequestHeader("If-Match") String etag,
                                 @RequestHeader("Idempotency-Key") String key, @RequestBody EditorImports.Commit input) {
        return imports.commit(user.getName(), workspace, batchId, revision, etag, key, input);
    }

    @PostMapping(REVISION + "/resume")
    @ResponseStatus(HttpStatus.ACCEPTED)
    EditorImports.Receipt resume(Authentication user, @RequestParam(required = false) String workspace,
                                 @PathVariable String batchId, @PathVariable long revision) {
        return imports.resume(user.getName(), workspace, batchId, revision);
    }
}
