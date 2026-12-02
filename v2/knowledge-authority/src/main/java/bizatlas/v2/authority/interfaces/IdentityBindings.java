package bizatlas.v2.authority.interfaces;

import java.util.Map;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** 首批隔离验收使用明确的可信 sub 到旧账号绑定。未绑定的主体无法访问权威数据。 */
@ConfigurationProperties("bizatlas.authority")
public record IdentityBindings(@DefaultValue Map<String, String> subjects) {
    public IdentityBindings {
        subjects = subjects == null ? Map.of() : Map.copyOf(subjects);
    }
}
