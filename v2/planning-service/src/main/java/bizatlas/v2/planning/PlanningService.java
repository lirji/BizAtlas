package bizatlas.v2.planning;

import bizatlas.contract.error.ValidationException;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** 项目规划演练在独立同版数据副本执行。 */
@SpringBootApplication
public class PlanningService {
    /** 写入显式启用并使用单独的规划写入副本。 */
    public static void main(String[] args) {
        String source = System.getenv("BIZATLAS_V2_PLANNING_JDBC_URL");
        boolean write = Boolean.parseBoolean(System.getenv("BIZATLAS_V2_PLANNING_WRITE_ENABLED"));
        if (source == null || !source.matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]{1,5}/bizatlas_v2_planning_[a-z0-9_]+(\\?connectionTimeZone=UTC)?")) {
            throw new ValidationException(PlanningErrorCode.REPLAY_DATABASE_INVALID);
        }
        if (write && !source.matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]{1,5}/bizatlas_v2_planning_write_[a-z0-9_]+(\\?connectionTimeZone=UTC)?")) {
            throw new ValidationException(PlanningErrorCode.WRITE_DATABASE_INVALID);
        }
        var app = new SpringApplication(PlanningService.class);
        app.run("--spring.datasource.url=" + source, "--bizatlas.planning.write-enabled=" + write);
    }
}
