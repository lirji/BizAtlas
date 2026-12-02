package bizatlas.v2.catalog;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/** 受控启动过程可从冻结的 V1 目录工件装载投影，普通请求无法触发安装。 */
@Component
class CatalogSeed implements ApplicationRunner {
    private final ReleaseCatalog catalog;
    private final ObjectMapper json;
    private final String seedPath;

    CatalogSeed(ReleaseCatalog catalog, ObjectMapper json, @Value("${bizatlas.catalog.seed-path:}") String seedPath) {
        this.catalog = catalog;
        this.json = json;
        this.seedPath = seedPath;
    }

    /** 导入失败时整段启动失败，以便发现并修复快照或数据库问题。 */
    @Override
    public void run(ApplicationArguments args) throws IOException {
        if (!seedPath.isBlank()) {
            try (var source = Files.newInputStream(Path.of(seedPath))) {
                catalog.install(json.readValue(source, CatalogSnapshot.class));
            }
        }
    }
}
