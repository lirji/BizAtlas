package bizatlas.draft;

import java.util.List;
import java.util.Map;

/** 兼容既有草稿 JSON。旧工作稿的结构化内容块允许缺省。 */
public record DraftContent(String title, String summary, String scope, String type, String topic, String domain,
                           Map<String, String> fields, List<Block> blocks) {
    /** 现有结构化内容块协议编码。 */
    public enum BlockKind { TEXT, TABLE, FLOW, CASE, PROTOTYPE }

    public record Block(BlockKind kind, String title, List<String> columns, List<List<String>> rows) {}
}
