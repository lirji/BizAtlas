package bizatlas.assistant;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

import org.springframework.core.io.ClassPathResource;

/** 生成模板按文件版本随制品发布，模板演进与用户提示和运行日志独立管理。 */
final class PromptTemplates {
    static final String ANSWER = load("business-answer-v1.txt");
    static final String TASK_ANSWER = load("business-answer-v3.txt");
    static final String DRAFT = load("candidate-draft-v1.txt");

    private PromptTemplates() {}

    private static String load(String file) {
        try {
            return new ClassPathResource("prompts/assistant/" + file).getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException error) {
            throw new UncheckedIOException("无法读取助手生成模板 " + file, error);
        }
    }
}
