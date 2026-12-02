package bizatlas.v2.authority;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import bizatlas.v2.authority.infrastructure.IdentityBindings;

/** 以独立进程验证 V2 对同版影子库的精确成员判断。 */
@SpringBootApplication
@EnableConfigurationProperties(IdentityBindings.class)
public class KnowledgeAuthority {
    /** 服务只绑定回环，使用隔离的 V2 连接。 */
    public static void main(String[] args) {
        SpringApplication.run(KnowledgeAuthority.class, args);
    }
}
