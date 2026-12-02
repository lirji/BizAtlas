package bizatlas;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/** BizAtlas 的 HTTP、访问控制和知识读取以一个部署单元启动。 */
@SpringBootApplication
@ConfigurationPropertiesScan
@MapperScan(basePackages = "bizatlas", annotationClass = org.apache.ibatis.annotations.Mapper.class)
public class BizAtlas {
    /** 让 Boot 在开始接收请求前验证数据库迁移。 */
    public static void main(String[] args) {
        SpringApplication.run(BizAtlas.class, args);
    }
}
