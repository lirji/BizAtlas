package bizatlas.common;

import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.Map;
import java.util.stream.StreamSupport;

/** 为版本化 JSON 文档提供稳定的字段读取语义。 */
public final class JsonFields {
    private JsonFields() {}

    /** 缺省及显式空字段均交由调用方按协议决定是否需要填写。 */
    public static String textField(JsonNode node, String key) {
        return node.hasNonNull(key) ? node.path(key).asText() : null;
    }

    /** SQL JSON 载荷保留节点原本的类型和序列化形式。 */
    public static String wire(JsonNode node, String key) {
        return node.hasNonNull(key) ? node.path(key).toString() : null;
    }

    /** 兼容既有目录把单值与数组都表示为可遍历字段的写法。 */
    public static List<String> strings(JsonNode node) {
        if (!node.isArray()) return node.isTextual() ? List.of(node.asText()) : List.of();
        return StreamSupport.stream(node.spliterator(), false).map(JsonNode::asText).toList();
    }

    /** 保存版本文档的属性顺序，支持稳定的投影和摘要。 */
    public static List<Map.Entry<String, JsonNode>> fields(JsonNode node) {
        return List.copyOf(node.properties());
    }
}
