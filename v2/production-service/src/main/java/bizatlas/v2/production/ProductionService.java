package bizatlas.v2.production;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** 草稿演练在独立生产数据副本中执行。 */
@SpringBootApplication
public class ProductionService {
    /** 写入必须显式启用，并使用与只读演练分开的副本。 */
    public static void main(String[] args) {
        String source = System.getenv("BIZATLAS_V2_PRODUCTION_JDBC_URL");
        boolean write = Boolean.parseBoolean(System.getenv("BIZATLAS_V2_PRODUCTION_DRAFT_WRITE_ENABLED"));
        if (source == null || !source.matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]{1,5}/bizatlas_v2_production_[a-z0-9_]+(\\?connectionTimeZone=UTC)?")) {
            throw new IllegalArgumentException("生产回放需要独立 V2 演练库");
        }
        if (write && !source.matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]{1,5}/bizatlas_v2_production_write_[a-z0-9_]+(\\?connectionTimeZone=UTC)?")) {
            throw new IllegalArgumentException("草稿写入需要单独的写入演练库");
        }
        var app = new SpringApplication(ProductionService.class);
        app.run("--spring.datasource.url=" + source, "--bizatlas.production.draft-write-enabled=" + write);
    }
}
