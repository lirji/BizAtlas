package bizatlas.knowledge;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import static bizatlas.knowledge.AtlasRead.cardId;

/** 研究包即时生成并交付，同一入口提供不含正文的预览。 */
@RestController
@RequestMapping("/api/v1")
class SystemPackApi {
    private final AtlasRead read;
    private final SystemPack packs;

    SystemPackApi(AtlasRead read, SystemPack packs) {
        this.read = read;
        this.packs = packs;
    }

    @PostMapping("/maps/{topic}/system-pack")
    ResponseEntity<byte[]> systemPack(Authentication user, HttpServletRequest request, @PathVariable String topic,
                                     @RequestParam String module, @RequestBody SystemPack.Request selection) {
        cardId(module);
        var result = read.open(user.getName(), request, view -> packs.build(view, topic, module, selection));
        var response = ResponseEntity.ok().contentType(result.type());
        if (result.filename() != null) {
            response.header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(result.filename()).build().toString());
        }
        return response.body(result.bytes());
    }
}
