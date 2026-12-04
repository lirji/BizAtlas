package bizatlas.v2.planning;

import java.util.regex.Pattern;

import bizatlas.contract.error.ValidationException;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** 项目规划演练在独立同版数据副本执行。 */
@SpringBootApplication
public class PlanningService {
    private static final String LOCAL_DATABASE = "jdbc:mysql://127\\.0\\.0\\.1:[0-9]{1,5}/";
    private static final String PLANNING_SCHEMA = "bizatlas_v2_planning_";
    private static final String SCHEMA_SUFFIX = "[a-z0-9_]+(\\?connectionTimeZone=UTC)?";
    private static final Pattern LOCAL_READ = Pattern.compile(LOCAL_DATABASE + PLANNING_SCHEMA + SCHEMA_SUFFIX);
    private static final Pattern LOCAL_WRITE = Pattern.compile(LOCAL_DATABASE + PLANNING_SCHEMA + "write_" + SCHEMA_SUFFIX);
    private static final Pattern CONTAINER_READ = Pattern.compile("jdbc:mysql://mysql:3306/" + PLANNING_SCHEMA + SCHEMA_SUFFIX);

    /** 容器演练单独启用固定私网寻址，写入仍只允许在宿主机上按原约定回放。 */
    public static void main(String[] args) {
        String source = System.getenv("BIZATLAS_V2_PLANNING_JDBC_URL");
        boolean write = Boolean.parseBoolean(System.getenv("BIZATLAS_V2_PLANNING_WRITE_ENABLED"));
        boolean isolatedContainer = Boolean.parseBoolean(System.getenv("BIZATLAS_V2_PLANNING_ISOLATED_CONTAINER"));
        validateDatabase(source, write, isolatedContainer);

        var app = new SpringApplication(PlanningService.class);
        String database = "--spring.datasource.url=" + source;
        if (isolatedContainer) {
            app.run(database, "--bizatlas.planning.write-enabled=false", "--bizatlas.planning.isolated-container=true",
                    "--server.address=0.0.0.0");
        } else {
            app.run(database, "--bizatlas.planning.write-enabled=" + write, "--bizatlas.planning.isolated-container=false");
        }
    }

    /** 在 Spring 建立连接前验证数据库隔离边界。 */
    static void validateDatabase(String source, boolean write, boolean isolatedContainer) {
        var allowed = isolatedContainer ? CONTAINER_READ : LOCAL_READ;
        if (source == null || !allowed.matcher(source).matches()) {
            throw new ValidationException(PlanningErrorCode.REPLAY_DATABASE_INVALID);
        }
        if (write && (isolatedContainer || !LOCAL_WRITE.matcher(source).matches())) {
            throw new ValidationException(PlanningErrorCode.WRITE_DATABASE_INVALID);
        }
    }
}
