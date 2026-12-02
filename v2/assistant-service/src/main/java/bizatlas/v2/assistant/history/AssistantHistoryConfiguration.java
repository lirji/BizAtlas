package bizatlas.v2.assistant.history;

import javax.sql.DataSource;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import com.zaxxer.hikari.HikariDataSource;
import org.apache.ibatis.session.SqlSessionFactory;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import tools.jackson.databind.ObjectMapper;

/** 可选的历史适配器只连接独立回环助手库，关闭时 CLI 与 MCP 无数据库依赖。 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(prefix = "bizatlas.assistant.history", name = "enabled", havingValue = "true")
@MapperScan(basePackageClasses = AssistantHistorySql.class)
@Import(AssistantHistoryApi.class)
public class AssistantHistoryConfiguration {
    @Bean(destroyMethod = "close")
    HikariDataSource assistantHistoryDatabase(@Value("${bizatlas.assistant.history.jdbc-url}") String url,
            @Value("${bizatlas.assistant.history.user}") String user, @Value("${bizatlas.assistant.history.password}") String password) {
        if (!url.matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]{1,5}/bizatlas_v2_assistant_history_[a-z0-9_]+(\\?connectionTimeZone=UTC)?")
                || user.isBlank() || password.isBlank()) {
            throw new IllegalArgumentException("助手历史只接受独立回环历史库及专用凭据");
        }
        var source = new HikariDataSource();
        source.setJdbcUrl(url);
        source.setUsername(user);
        source.setPassword(password);
        source.setReadOnly(true);
        source.setMaximumPoolSize(4);
        source.setConnectionTimeout(3000);
        return source;
    }

    @Bean
    SqlSessionFactory sqlSessionFactory(DataSource source) throws Exception {
        var configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setConfiguration(configuration);
        factory.setMapperLocations(new ClassPathResource("mapper/AssistantHistoryMapper.xml"));
        return factory.getObject();
    }

    @Bean(destroyMethod = "close")
    AssistantHistoryReads assistantHistoryReads(AssistantHistorySql history, DataSource source, ObjectMapper json) {
        return new AssistantHistoryReads(history, new DataSourceTransactionManager(source), json);
    }
}
