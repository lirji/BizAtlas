package bizatlas.v2.assistant.history;

import bizatlas.contract.error.ValidationException;

import bizatlas.v2.assistant.AssistantErrorCode;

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
@Import({AssistantHistoryApi.class, AssistantSessionWriteApi.class, AssistantProductionGapApi.class,
        AssistantPersonalMemoryApi.class, AssistantPersonalMemoryApi.Writes.class, AssistantPersonalMemoryApi.Errors.class,
        AssistantTeamMemoryApi.class, AssistantTeamMemoryApi.Writes.class})
public class AssistantHistoryConfiguration {
    @Bean(destroyMethod = "close")
    HikariDataSource assistantHistoryDatabase(@Value("${bizatlas.assistant.history.jdbc-url}") String url,
            @Value("${bizatlas.assistant.history.user}") String user, @Value("${bizatlas.assistant.history.password}") String password,
            @Value("${bizatlas.assistant.history.write-enabled}") boolean write) {
        if (!url.matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]{1,5}/bizatlas_v2_assistant_history_[a-z0-9_]+(\\?connectionTimeZone=UTC)?")
                || user.isBlank() || password.isBlank()) {
            throw new ValidationException(AssistantErrorCode.HISTORY_DATABASE_INVALID);
        }
        if (write && !url.matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]{1,5}/bizatlas_v2_assistant_history_write_[a-z0-9_]+(\\?connectionTimeZone=UTC)?")) {
            throw new ValidationException(AssistantErrorCode.HISTORY_WRITE_DATABASE_INVALID);
        }
        var source = new HikariDataSource();
        source.setJdbcUrl(url);
        source.setUsername(user);
        source.setPassword(password);
        source.setReadOnly(!write);
        // 条件插入的重复空更新必须回报 0，才能保持原有审计不被重放。
        source.addDataSourceProperty("useAffectedRows", "true");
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
        factory.setMapperLocations(new ClassPathResource("mapper/AssistantHistoryMapper.xml"),
                new ClassPathResource("mapper/AssistantPersonalMemoryMapper.xml"),
                new ClassPathResource("mapper/AssistantAutomaticMemoryMapper.xml"),
                new ClassPathResource("mapper/AssistantTeamMemoryMapper.xml"));
        return factory.getObject();
    }

    @Bean(destroyMethod = "close")
    AssistantHistoryReads assistantHistoryReads(AssistantHistorySql history, AssistantPersonalMemorySql memory,
            AssistantAutomaticMemorySql automatic, DataSource source, ObjectMapper json,
            @Value("${bizatlas.assistant.history.automatic-memory-enabled:false}") boolean automaticEnabled) {
        return new AssistantHistoryReads(history, memory, automatic, automaticEnabled, new DataSourceTransactionManager(source), json);
    }

    @Bean
    AssistantPersonalMemory assistantPersonalMemory(AssistantPersonalMemorySql memory, AssistantHistoryReads authority,
            AssistantAutomaticMemorySql automatic, DataSource source) {
        return new AssistantPersonalMemory(memory, authority, automatic, new DataSourceTransactionManager(source));
    }

    @Bean
    AssistantAutomaticMemory assistantAutomaticMemory(
            @Value("${bizatlas.assistant.history.automatic-memory-enabled:false}") boolean available, AssistantAutomaticMemorySql store,
            AssistantPersonalMemorySql rows, AssistantPersonalMemory personal, AssistantHistoryReads authority, DataSource source) {
        return new AssistantAutomaticMemory(available, store, rows, personal, authority, new DataSourceTransactionManager(source));
    }

    @Bean
    @ConditionalOnProperty(prefix = "bizatlas.assistant.history", name = "team-memory-enabled", havingValue = "true")
    AssistantTeamMemory assistantTeamMemory(AssistantTeamMemorySql shares, AssistantPersonalMemory personal,
                                           AssistantHistoryReads authority, DataSource source) {
        return new AssistantTeamMemory(shares, personal, authority, new DataSourceTransactionManager(source));
    }

    @Bean
    @ConditionalOnProperty(prefix = "bizatlas.assistant.history", name = "write-enabled", havingValue = "true")
    AssistantSessionWrites assistantSessionWrites(AssistantHistorySql history, AssistantHistoryReads authority,
            AssistantAutomaticMemory automatic, DataSource source) {
        return new AssistantSessionWrites(history, authority, automatic, new DataSourceTransactionManager(source));
    }

    @Bean
    @ConditionalOnProperty(prefix = "bizatlas.assistant.history", name = "write-enabled", havingValue = "true")
    AssistantTurnWrites assistantTurnWrites(AssistantHistorySql history, AssistantHistoryReads authority, AssistantPersonalMemory memory,
            AssistantAutomaticMemory automatic, DataSource source, ObjectMapper json) {
        return new AssistantTurnWrites(history, authority, memory, automatic, new DataSourceTransactionManager(source), json);
    }
}
