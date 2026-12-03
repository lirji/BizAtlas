package bizatlas.v2.production;

import bizatlas.contract.error.ValidationException;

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
            throw new ValidationException(ProductionErrorCode.REPLAY_DATABASE_INVALID);
        }
        if (write && !source.matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]{1,5}/bizatlas_v2_production_write_[a-z0-9_]+(\\?connectionTimeZone=UTC)?")) {
            throw new ValidationException(ProductionErrorCode.WRITE_DATABASE_INVALID);
        }
        var app = new SpringApplication(ProductionService.class);
        app.run("--spring.datasource.url=" + source, "--bizatlas.production.draft-write-enabled=" + write);
    }
}
