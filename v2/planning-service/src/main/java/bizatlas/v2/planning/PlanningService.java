package bizatlas.v2.planning;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** 项目读取在独立规划数据副本中执行，不连接 V1 日常工作库。 */
@SpringBootApplication
public class PlanningService {
    /** 以明确的演练库和独立只读凭据启动。 */
    public static void main(String[] args) {
        String source = System.getenv("BIZATLAS_V2_PLANNING_JDBC_URL");
        if (source == null || !source.matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]{1,5}/bizatlas_v2_planning_[a-z0-9_]+(\\?connectionTimeZone=UTC)?")) {
            throw new IllegalArgumentException("规划回放需要独立 V2 演练库");
        }
        var app = new SpringApplication(PlanningService.class);
        app.run("--spring.datasource.url=" + source);
    }
}
