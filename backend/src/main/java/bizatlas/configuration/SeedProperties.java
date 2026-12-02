package bizatlas.configuration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** 本机发行安装与初始账户使用同一组种子配置。 */
@ConfigurationProperties("bizatlas.seed")
public record SeedProperties(
        @DefaultValue("120") int installTimeoutSeconds,
        @DefaultValue("") String password,
        @DefaultValue("") String readerPassword
) {
    /** 保留可排障的安装时限，并避免将种子凭据写入日志。 */
    @Override
    public String toString() {
        return "SeedProperties[installTimeoutSeconds=" + installTimeoutSeconds + "]";
    }
}
