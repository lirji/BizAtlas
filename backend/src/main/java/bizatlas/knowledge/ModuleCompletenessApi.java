package bizatlas.knowledge;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** 工作台按固定探索发行核对实际资料，权限沿用读取栅栏。 */
@RestController
final class ModuleCompletenessApi {
    private final AtlasRead read;
    private final ModuleCompleteness completeness;

    ModuleCompletenessApi(AtlasRead read, ModuleCompleteness completeness) {
        this.read = read;
        this.completeness = completeness;
    }

    @GetMapping("/api/v1/manage/module-completeness")
    ModuleCompleteness.Report matrix(Authentication user, HttpServletRequest request) {
        return read.open(user.getName(), request, completeness::read);
    }
}
