package bizatlas.v2.authority;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import bizatlas.v2.authority.infrastructure.IdentityBindings;
import bizatlas.v2.authority.infrastructure.GovernanceRelay;

/** 以独立进程验证 V2 对同版影子库的精确成员判断。 */
@SpringBootApplication
@EnableConfigurationProperties(IdentityBindings.class)
public class KnowledgeAuthority {
    /** 服务只绑定回环，使用隔离的 V2 连接。 */
    public static void main(String[] args) throws Exception {
        var application = new SpringApplication(KnowledgeAuthority.class);
        if (args.length == 1 && "relay-governance".equals(args[0])) {
            application.setWebApplicationType(WebApplicationType.NONE);
            try (var context = application.run("--bizatlas.authority.relay.enabled=true")) {
                context.getBean(GovernanceRelay.class).sendNext();
            }
        } else {
            application.run(args);
        }
    }
}
