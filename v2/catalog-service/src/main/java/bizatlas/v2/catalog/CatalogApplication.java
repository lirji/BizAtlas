package bizatlas.v2.catalog;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

/** 独立目录服务读取固定发行的模块投影。 */
@SpringBootApplication
@EnableConfigurationProperties(CatalogCacheSettings.class)
public class CatalogApplication {
    /** 以当前服务独立连接和身份配置启动。 */
    public static void main(String[] args) {
        SpringApplication.run(CatalogApplication.class, args);
    }
}
