package bizatlas.v2.resources;

import java.io.IOException;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import software.amazon.awssdk.core.exception.SdkException;
import tools.jackson.core.JacksonException;

/** 返回经过精确授权和完整性校验的 PNG，存储对象地址留在服务内部。 */
@RestController
class ResourceApi {
    static final String PATH = "/api/v2/resources/reference/releases/{sequence}/knowledge/{id}/{version}/images/{asset}";
    private final ReferenceAssets assets;
    private final ResourceAccess access;
    private final StorageProvider storage;

    ResourceApi(ReferenceAssets assets, ResourceAccess access, StorageProvider storage) {
        this.assets = assets;
        this.access = access;
        this.storage = storage;
    }

    /** 存储允许较慢读取。返回字节之前再次核对，避免途中撤权仍披露。 */
    @GetMapping(PATH)
    ResponseEntity<byte[]> image(@AuthenticationPrincipal Jwt caller, @PathVariable int sequence, @PathVariable String id,
                                 @PathVariable int version, @PathVariable String asset) throws IOException, InterruptedException {
        ReferenceAssets.Key key;
        try {
            key = new ReferenceAssets.Key(sequence, id, version, asset);
        } catch (IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        String token = caller.getTokenValue();
        var ticket = access.authorize(key, token);
        if (ticket == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        String digest = ticket.digest() == null ? assets.digest(key) : ticket.digest();
        if (digest == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        // 内容摘要是内部对象地址。存储读出后还需复核知识版本和用途，以覆盖读取期间的撤回或撤权。
        var image = storage.read(digest);
        if (!ticket.equals(access.authorize(key, token))) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.IMAGE_PNG).body(image.bytes());
    }

    @ExceptionHandler(ResourceAccess.ScopeRejected.class)
    ResponseEntity<Void> forbidden() {
        return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
    }

    @ExceptionHandler({IOException.class, InterruptedException.class, SdkException.class, JacksonException.class})
    ResponseEntity<Void> unavailable(Exception error) {
        if (error instanceof InterruptedException) {
            Thread.currentThread().interrupt();
        }
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
    }
}
