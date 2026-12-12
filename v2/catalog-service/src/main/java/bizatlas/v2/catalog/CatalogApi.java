package bizatlas.v2.catalog;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import bizatlas.v2.contracts.directory.ReferenceDirectoryAccess;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** 查询显式固定到发行编号，避免把最新目录作为历史请求的隐式替代。 */
@RestController
@RequestMapping("/api/v2/catalog/releases")
class CatalogApi {
    private static final Logger LOGGER = LoggerFactory.getLogger(CatalogApi.class);
    private static final String MODULE_READ = "CATALOG_MODULE_READ";
    private static final String MODULE_NOT_FOUND = "未找到指定发行中的模块";
    private final ReleaseCatalog catalog;
    private final ReferenceDirectoryAccess access;

    /** 授权依赖单独计时，暖缓存命中与授权拒绝均计入。 */
    private final Timer authorization;

    CatalogApi(ReleaseCatalog catalog, ReferenceDirectoryAccess access, MeterRegistry meters) {
        authorization = meters.timer(CatalogLookupCache.PHASE_METRIC, "phase", "authorization");
        this.catalog = catalog;
        this.access = access;
    }

    /** 从当前调用者获准的参考目录读取精确模块。 */
    @GetMapping("/{sequence}/modules/{moduleKey}")
    CatalogEntry module(@PathVariable int sequence, @PathVariable String moduleKey, @AuthenticationPrincipal Jwt caller) {
        authorization.record(() -> access.require(sequence, caller.getTokenValue()));
        var authorized = catalog.find(sequence, moduleKey)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, MODULE_NOT_FOUND));
        LOGGER.atDebug().addKeyValue("event.code", MODULE_READ).log("目录模块读取成功");
        return authorized;
    }
}
