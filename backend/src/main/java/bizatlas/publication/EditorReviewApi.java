package bizatlas.publication;

import java.util.List;

import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

/** 管理端按工作空间读取审阅队列，使用端只消费已纳入探索清单的结果。 */
@RestController
@RequestMapping("/api/v1/manage")
class EditorReviewApi {
    private final EditorReview editor;

    EditorReviewApi(EditorReview editor) { this.editor = editor; }

    @GetMapping("/reviews")
    List<EditorReview.Review> queue(Authentication user, @RequestParam(required = false) String workspace) {
        return editor.queue(user.getName(), workspace);
    }

    @GetMapping("/drafts/{draft}/reviews")
    List<EditorReview.Review> history(Authentication user, @RequestParam(required = false) String workspace, @PathVariable String draft) {
        return editor.history(user.getName(), workspace, draft);
    }

    @PostMapping("/drafts/{draft}/reviews")
    EditorReview.Review submit(Authentication user, @RequestParam(required = false) String workspace, @PathVariable String draft,
                               @RequestBody EditorReview.Submit request) {
        return editor.submit(user.getName(), workspace, draft, request);
    }

    @GetMapping("/reviews/{id}")
    EditorReview.Review review(Authentication user, @RequestParam(required = false) String workspace, @PathVariable long id) {
        return editor.get(user.getName(), workspace, id);
    }

    @PostMapping("/reviews/{id}/decision")
    EditorReview.Review decide(Authentication user, @RequestParam(required = false) String workspace, @PathVariable long id,
                               @RequestBody EditorReview.Decision request) {
        return editor.decide(user.getName(), workspace, id, request);
    }

    @GetMapping(value = "/reviews/{id}/images/{asset}", produces = MediaType.IMAGE_PNG_VALUE)
    ResponseEntity<byte[]> preview(Authentication user, @RequestParam(required = false) String workspace,
                                   @PathVariable long id, @PathVariable String asset) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.IMAGE_PNG)
                .body(editor.previewAsset(user.getName(), workspace, id, asset));
    }
}
