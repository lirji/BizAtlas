package bizatlas.v2.gateway;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** V2 网关承载路由与入口认证，业务读取和授权复核留在下游。 */
@SpringBootApplication
public class GatewayApplication {
    /** 独立启动网关，便于验证服务发现和回退。 */
    public static void main(String[] args) {
        SpringApplication.run(GatewayApplication.class, args);
    }
}
