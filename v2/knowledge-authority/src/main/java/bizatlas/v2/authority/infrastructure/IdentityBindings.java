package bizatlas.v2.authority.infrastructure;

import java.util.Map;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** 为旧数据的只读回放保留显式测试映射。常规服务使用权威库中的发行者及主体登记。 */
@ConfigurationProperties("bizatlas.authority")
public record IdentityBindings(boolean fixtureBindings, @DefaultValue Map<String, String> subjects) {
    public IdentityBindings {
        subjects = subjects == null ? Map.of() : Map.copyOf(subjects);
    }
}
