package bizatlas.publication;

import java.io.IOException;

import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

/** 管理端编辑操作走真实存储，知识使用端始终按可读发行投影。 */
@RestController
@RequestMapping("/api/v1/manage/drafts")
class EditorApi {
    private final DraftEditor editor;

    EditorApi(DraftEditor editor) { this.editor = editor; }

    @GetMapping
    DraftEditor.Listing list(Authentication user, @RequestParam(required = false) String workspace) {
        return editor.list(user.getName(), workspace);
    }

    @GetMapping("/{id}")
    DraftEditor.Draft draft(Authentication user, @RequestParam(required = false) String workspace, @PathVariable String id) {
        return editor.get(user.getName(), workspace, id);
    }

    @PutMapping("/{id}")
    DraftEditor.Draft save(Authentication user, @RequestParam(required = false) String workspace,
                           @PathVariable String id, @RequestBody DraftEditor.Save command) {
        return editor.save(user.getName(), workspace, id, command);
    }

    @PutMapping(value = "/{id}/images/{asset}", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    EditorMapper.ImageRow upload(Authentication user, @RequestParam(required = false) String workspace,
                                 @PathVariable String id, @PathVariable String asset, @RequestParam MultipartFile file,
                                 @RequestParam String caption, @RequestParam String alt,
                                 @RequestParam DraftEditor.Reuse reuse, @RequestParam(required = false) String sourceUrl,
                                 @RequestParam String permissionNote) throws IOException {
        return editor.addImage(user.getName(), workspace, id, asset, caption, alt, reuse, sourceUrl, permissionNote, file.getBytes());
    }

    @GetMapping(value = "/{id}/images/{asset}", produces = MediaType.IMAGE_PNG_VALUE)
    ResponseEntity<byte[]> image(Authentication user, @RequestParam(required = false) String workspace,
                                 @PathVariable String id, @PathVariable String asset) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.IMAGE_PNG)
                .body(editor.image(user.getName(), workspace, id, asset));
    }
}
