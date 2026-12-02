package bizatlas.v2.graph;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;

/** 本地运行回执的投影输入。仅接受经 V1 权威关系页导出的准确版本和闭合端点。 */
record ReferenceGraph(Release release, String root, int maxDepth, List<Node> nodes, List<Edge> edges, String graphSha256) {
    private static final int MAX_ITEMS = 750;
    private static final String INVALID = "参考图谱快照的发行、摘要或精确关系无效";

    static ReferenceGraph read(Path path, ObjectMapper json) throws IOException, NoSuchAlgorithmException {
        if (Files.size(path) > 8_000_000) {
            throw new IllegalArgumentException(INVALID);
        }
        byte[] bytes = Files.readAllBytes(path);
        var fields = json.readValue(bytes, new TypeReference<Map<String, Object>>() {});
        var expected = fields.remove("graphSha256");
        byte[] canonical = json.writer().with(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS).writeValueAsBytes(fields);
        var digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical));
        if (!digest.equals(expected)) {
            throw new IllegalArgumentException(INVALID);
        }
        return json.readValue(bytes, ReferenceGraph.class);
    }

    ReferenceGraph {
        if (release == null || !"reference".equals(release.workspace()) || !"EXPLORE".equals(release.channel())
                || release.sequence() <= 0 || maxDepth < 1 || maxDepth > 3 || nodes == null || nodes.isEmpty()
                || edges == null || edges.isEmpty() || nodes.size() > MAX_ITEMS || edges.size() > MAX_ITEMS) {
            throw new IllegalArgumentException(INVALID);
        }
        var refs = new HashSet<String>();
        for (var node : nodes) {
            if (!exact(node.ref()) || node.title() == null || node.title().isBlank() || !refs.add(node.ref())) {
                throw new IllegalArgumentException(INVALID);
            }
        }
        if (!refs.contains(root)) {
            throw new IllegalArgumentException(INVALID);
        }
        var relations = new HashSet<String>();
        for (var edge : edges) {
            if (!exact(edge.ref()) || !refs.contains(edge.source()) || !refs.contains(edge.target())
                    || edge.type() == null || edge.type().isBlank() || !relations.add(edge.ref())) {
                throw new IllegalArgumentException(INVALID);
            }
        }
        nodes = List.copyOf(nodes);
        edges = List.copyOf(edges);
    }

    private static boolean exact(String value) {
        return value != null && value.matches("[a-z0-9.-]{1,191}@[1-9][0-9]{0,9}");
    }

    record Release(String workspace, String channel, int sequence, String selection, String taxonomyVersion) {}
    record Node(String ref, String title) {}

    record Edge(String ref, String source, String target, String type, String reason,
                Object conditions, String strength, String declaredLevel) {
        Map<String, Object> parameters(ObjectMapper json) {
            var fields = new LinkedHashMap<String, Object>();
            fields.put("ref", ref);
            fields.put("source", source);
            fields.put("target", target);
            fields.put("type", type);
            fields.put("reason", reason);
            fields.put("conditionsJson", conditions == null ? null : json.writeValueAsString(conditions));
            fields.put("strength", strength);
            fields.put("declaredLevel", declaredLevel);
            return fields;
        }
    }
}
