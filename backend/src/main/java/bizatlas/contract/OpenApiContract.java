package bizatlas.contract;

import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.util.List;

/** 对外服务仅披露当前实现支持的评审版 HTTP 契约。 */
@RestController
class OpenApiContract {
    private final JsonNode contract;

    OpenApiContract(ObjectMapper json) throws IOException {
        try (var input = new ClassPathResource("contract/openapi.draft.json").getInputStream()) {
            var definitions = (ObjectNode) json.readTree(input);
            var paths = (ObjectNode) definitions.get("paths");
            for (var path : List.copyOf(paths.properties())) {
                var methods = (ObjectNode) path.getValue();
                for (var operation : List.copyOf(methods.properties())) {
                    var definition = operation.getValue();
                    if (!"0.1".equals(definition.path("x-mvp").asText("")) && !definition.path("x-implemented").asBoolean()) {
                        methods.remove(operation.getKey());
                    }
                }
                if (methods.isEmpty()) paths.remove(path.getKey());
            }
            contract = definitions;
        }
    }

    /** 来源为仓库固定契约，避免产生另一份运行时模型。 */
    @GetMapping(value = "/api/v1/openapi.json", produces = MediaType.APPLICATION_JSON_VALUE)
    JsonNode contract() {
        return contract;
    }
}
