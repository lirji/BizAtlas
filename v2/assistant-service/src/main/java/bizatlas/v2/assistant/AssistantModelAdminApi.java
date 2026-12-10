package bizatlas.v2.assistant;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.ObjectMapper;

/** 返回治理台当前实例的实际配置和计量，供应商审批及密钥只由受控配置发布。 */
@RestController
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
final class AssistantModelAdminApi {
    static final String PATH = "/api/v2/assistant/reference/model-administration";
    private final MeterRegistry meters;
    private final ObjectMapper json;
    private final List<String> promptVersions;

    AssistantModelAdminApi(MeterRegistry meters, ObjectMapper json) throws IOException {
        this.meters = meters;
        this.json = json;
        promptVersions = Arrays.stream(new PathMatchingResourcePatternResolver().getResources("classpath:/prompts/*.txt"))
                .map(Resource::getFilename).filter(java.util.Objects::nonNull)
                .map(name -> name.substring(0, name.length() - 4)).sorted().toList();
    }

    /** 调用日志沿现有追踪运维入口核对。浏览器只取得聚合计量及登记信息。 */
    @GetMapping(PATH)
    ResponseEntity<Overview> overview() {
        var usage = meters.find("bizatlas.assistant.tokens").counters().stream().map(AssistantModelAdminApi::usage).toList();
        var estimated = meters.find("bizatlas.assistant.estimated.cost").counters().stream()
                .map(counter -> new Estimate(counter.getId().getTag("model"), counter.getId().getTag("currency"), counter.count())).toList();
        var tools = Arrays.stream(AssistantReadTools.ReadTool.values()).map(tool -> tool.definition().getToolDefinition().name()).toList();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(
                new Overview(AssistantModelRouter.deployed().administration(json), promptVersions, tools, usage, estimated));
    }

    private static Usage usage(Counter meter) {
        return new Usage(meter.getId().getTag("model"), meter.getId().getTag("direction"), (long) meter.count());
    }

    record Overview(AssistantModelRouter.Administration model, List<String> promptVersions, List<String> readTools,
                    List<Usage> processTokens, List<Estimate> processEstimatedCost) {}
    record Estimate(String model, String currency, double amount) {}
    record Usage(String model, String direction, long tokens) {}
}
