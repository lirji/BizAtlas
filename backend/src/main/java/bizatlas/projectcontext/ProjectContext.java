package bizatlas.projectcontext;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonValue;

/** 持久化项目上下文，同时兼容现有 HTTP 和历史项目快照。 */
public record ProjectContext(String goal, String background, String industry, String mode, String terminal, String role,
                             List<Choice> systems) {
    /** 选型决定显式保留既有持久化代码。 */
    public enum Decision {
        REQUIRED("REQUIRED"), RECOMMENDED("RECOMMENDED"), OPTIONAL("OPTIONAL"), UNCONFIRMED("UNCONFIRMED");

        private final String code;

        Decision(String code) {
            this.code = code;
        }

        /** 发行锁定的 API 与存储编码。 */
        @JsonValue
        public String code() {
            return code;
        }
    }

    public record Choice(String topic, String module, Decision decision) {}
}
