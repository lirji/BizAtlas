package bizatlas.v2.catalog;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** 查询显式固定到发行编号，避免把最新目录作为历史请求的隐式替代。 */
@RestController
@RequestMapping("/api/v2/catalog/releases")
class CatalogApi {
    private static final String MODULE_NOT_FOUND = "未找到指定发行中的模块";
    private final ReleaseCatalog catalog;

    CatalogApi(ReleaseCatalog catalog) {
        this.catalog = catalog;
    }

    /** 从当前调用者获准的参考目录读取精确模块。 */
    @GetMapping("/{sequence}/modules/{moduleKey}")
    CatalogEntry module(@PathVariable int sequence, @PathVariable String moduleKey) {
        return catalog.find(sequence, moduleKey)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, MODULE_NOT_FOUND));
    }
}
