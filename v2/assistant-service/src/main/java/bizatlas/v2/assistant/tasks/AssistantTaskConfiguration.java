package bizatlas.v2.assistant.tasks;

import javax.sql.DataSource;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;

import bizatlas.v2.assistant.history.AssistantHistoryReads;

/** 实验任务只有独立写库和专用任务开关同时开启才注册，复用现有助手库连接池。 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(prefix = "bizatlas.assistant", name = {"history.enabled", "history.write-enabled", "tasks.enabled"}, havingValue = "true")
@MapperScan(basePackageClasses = AssistantTaskSql.class)
@Import(AssistantTaskApi.class)
public class AssistantTaskConfiguration {
    @Bean
    AssistantTasks assistantTasks(AssistantTaskSql tasks, AssistantHistoryReads authority, DataSource source) {
        return new AssistantTasks(tasks, authority, new DataSourceTransactionManager(source));
    }
}
