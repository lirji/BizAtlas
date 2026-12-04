package bizatlas.v2.assistant;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** MCP 以本机标准流提供只读工具，使用调用进程已配置的个人授权。 */
@SpringBootApplication
class McpStdioRuntime {
    static void serve() {
        var app = new SpringApplication(McpStdioRuntime.class);
        app.setWebApplicationType(WebApplicationType.NONE);
        app.run("--spring.main.banner-mode=off", "--logging.level.root=OFF", "--spring.main.keep-alive=true",
                "--logging.config=classpath:logback-mcp.xml", "--spring.cloud.nacos.discovery.enabled=false",
                "--spring.ai.mcp.server.stdio=true", "--spring.ai.mcp.server.name=bizatlas-v2-reference",
                "--spring.ai.mcp.server.version=2.0.0", "--spring.ai.mcp.server.capabilities.resource=false",
                "--spring.ai.mcp.server.capabilities.prompt=false", "--spring.ai.mcp.server.capabilities.completion=false");
    }

    @Bean
    McpAccess mcpAccess(ObjectMapper json) {
        return new McpAccess(json);
    }

    @Bean
    ReferenceTools referenceTools(ObjectMapper json, McpAccess access) {
        return new ReferenceTools(json, access);
    }

    @Bean
    List<SyncToolSpecification> knowledgeMcpTools(ObjectMapper json, McpAccess access) {
        return new KnowledgeMcpTools(json, access).specifications();
    }

    /** 公开经过权限复查的路径和数值结果，用例逻辑与命令共用。 */
    public record ReferenceTools(ObjectMapper json, McpAccess access) {
        private static final String READ_PATH = "read_reference_path";
        private static final String CALCULATE_FORMULA = "calculate_reference_formula";
        /** 返回指定发行已授权的精确关系路径。 */
        @McpTool(name = READ_PATH, description = "核对指定发行、起点和终点的一条业务关系路径",
                annotations = @McpTool.McpAnnotations(readOnlyHint = true, destructiveHint = false,
                        idempotentHint = true, openWorldHint = false))
        public JsonNode graph(
                @McpToolParam(description = "精确探索发行编号", required = true) long sequence,
                @McpToolParam(description = "起点的 id@version", required = true) String root,
                @McpToolParam(description = "终点的 id@version", required = true) String target) throws Exception {
            boolean accepted = false;
            try {
                var result = GraphReference.path(Long.toString(sequence), root, target, access.bearer());
                accepted = true;
                return result;
            } finally {
                access.audit(READ_PATH, accepted);
            }
        }

        /** 计算已授权发行中由数值事实支持的指定公式。 */
        @McpTool(name = CALCULATE_FORMULA, description = "按授权的知识公式计算结构化数值，返回精确引用和待核条件",
                annotations = @McpTool.McpAnnotations(readOnlyHint = true, destructiveHint = false,
                        idempotentHint = true, openWorldHint = false))
        public ReferenceFormula.Receipt calculate(
                @McpToolParam(description = "精确探索发行编号", required = true) long sequence,
                @McpToolParam(description = "知识稳定标识", required = true) String knowledgeId,
                @McpToolParam(description = "知识修订", required = true) long version,
                @McpToolParam(description = "发行中登记的公式名称", required = true) String label,
                @McpToolParam(description = "事实字段与十进制数值的映射", required = true) Map<String, BigDecimal> facts) throws Exception {
            boolean accepted = false;
            try {
                var result = ReferenceFormula.compute(Long.toString(sequence), knowledgeId, Long.toString(version), label,
                        json.valueToTree(facts), access.bearer());
                accepted = true;
                return result;
            } finally {
                access.audit(CALCULATE_FORMULA, accepted);
            }
        }
    }
}
