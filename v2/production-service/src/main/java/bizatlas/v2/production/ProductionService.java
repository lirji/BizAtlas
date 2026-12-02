package bizatlas.v2.production;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** 草稿读取在独立生产数据副本中执行，不连接 V1 日常工作库。 */
@SpringBootApplication
public class ProductionService {
    /** 以明确的演练库和独立只读凭据启动。 */
    public static void main(String[] args) {
        String source = System.getenv("BIZATLAS_V2_PRODUCTION_JDBC_URL");
        if (source == null || !source.matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]{1,5}/bizatlas_v2_production_[a-z0-9_]+(\\?connectionTimeZone=UTC)?")) {
            throw new IllegalArgumentException("生产回放需要独立 V2 演练库");
        }
        var app = new SpringApplication(ProductionService.class);
        app.run("--spring.datasource.url=" + source);
    }
}
