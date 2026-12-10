package bizatlas.v2.graph;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import org.neo4j.driver.SessionConfig;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import bizatlas.contract.error.SystemException;
import bizatlas.contract.error.ValidationException;

/** 将已复核的批次拓扑装入独立 Neo4j 演练库，复用现有发行代与原子回执。 */
final class StagedReleaseTopology {
    private static final Pattern SHA256 = Pattern.compile("[a-f0-9]{64}");
    private static final Pattern STAGING_NAMESPACE = Pattern.compile("batch-rehearsal-[a-z0-9]{1,16}");
    // 同一个批次回执也可携带分类、全文和媒体输入，整份文件仍沿用投影预算。
    private static final int MAX_ARTIFACT_BYTES = 64 * 1024 * 1024;
    private static final String STAGE_ENDPOINT_ENV = "BIZATLAS_V2_GRAPH_STAGE_NEO4J_URI";

    private StagedReleaseTopology() {}

    /** 先确认文件与目标，再使用专用数据库，避免同端口误指向默认生产库。 */
    static Receipt stage(Path artifact, String approvedSha, ObjectMapper json) throws IOException {
        String namespace = GraphWithdrawal.namespace();
        URI endpoint = target(namespace, System.getenv(STAGE_ENDPOINT_ENV));
        var graph = read(artifact, approvedSha, json);
        try (var driver = GraphProjection.newDriver(endpoint);
             var session = driver.session(SessionConfig.forDatabase(namespace))) {
            var receipt = ReleaseTopology.install(session, namespace, graph);
            if (receipt.policyEpoch() != graph.epoch() || !receipt.graphSha256().equals(graph.digest())
                    || receipt.nodes() != graph.nodes().size() || receipt.edges() != graph.edges().size()) {
                throw new SystemException(GraphErrorCode.STAGE_RECEIPT_MISMATCH);
            }
            return new Receipt(namespace, approvedSha, receipt);
        }
    }

    static URI target(String namespace, String rawEndpoint) {
        if (namespace == null || !STAGING_NAMESPACE.matcher(namespace).matches() || rawEndpoint == null) {
            throw new ValidationException(GraphErrorCode.STAGE_TARGET_INVALID);
        }
        URI endpoint;
        try {
            endpoint = URI.create(rawEndpoint);
        } catch (IllegalArgumentException invalid) {
            throw new ValidationException(GraphErrorCode.STAGE_TARGET_INVALID);
        }
        if (!"bolt".equals(endpoint.getScheme()) || !"127.0.0.1".equals(endpoint.getHost())
                || endpoint.getPort() < 1024 || endpoint.getPort() > 65535 || !"".equals(endpoint.getRawPath())
                || endpoint.getRawUserInfo() != null || endpoint.getRawQuery() != null || endpoint.getRawFragment() != null) {
            throw new ValidationException(GraphErrorCode.STAGE_TARGET_INVALID);
        }
        return endpoint;
    }

    /** 批次摘要由操作员显式传入，图谱摘要从实际精确引用重新计算。 */
    static ReleaseTopology.Publication read(Path artifact, String approvedSha, ObjectMapper json) throws IOException {
        if (approvedSha == null || !SHA256.matcher(approvedSha).matches()
                || !Files.isRegularFile(artifact) || Files.size(artifact) > MAX_ARTIFACT_BYTES) {
            throw invalidInput();
        }
        JsonNode root;
        try (var input = Files.newInputStream(artifact)) {
            byte[] bytes = input.readNBytes(MAX_ARTIFACT_BYTES + 1);
            if (bytes.length > MAX_ARTIFACT_BYTES) throw invalidInput();
            root = json.reader().with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
                    .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(bytes);
        } catch (JacksonException malformed) {
            throw invalidInput();
        }

        if (root == null || !root.isObject() || !root.path("sha256").isString()
                || !approvedSha.equals(root.path("sha256").asString())) {
            throw invalidInput();
        }
        long sequence = integer(root.path("candidateRelease"), ReleaseTopology.MAX_SEQUENCE);
        long epoch = integer(root.path("basePolicyEpoch"), Long.MAX_VALUE);
        var proof = root.path("projectionInputs").path("graph");
        var graphEdges = root.path("graphEdges");
        var expectedDigest = proof.path("sha256").asString("");
        if (!proof.path("sha256").isString() || !SHA256.matcher(expectedDigest).matches()
                || !graphEdges.isArray() || graphEdges.size() > ReleaseTopology.MAX_EDGES
                || graphEdges.size() != count(proof.path("count"))) {
            throw invalidInput();
        }
        var nodes = new LinkedHashSet<String>();
        var refs = new HashSet<String>();
        var edges = new ArrayList<Map<String, String>>(graphEdges.size());
        for (var edge : graphEdges) {
            String ref = edge.path("ref").asString("");
            String source = edge.path("source").asString("");
            String target = edge.path("target").asString("");
            if (!edge.isObject() || edge.size() != 3 || !edge.path("ref").isString()
                    || !edge.path("source").isString() || !edge.path("target").isString()
                    || !ReleaseTopology.precise(ref) || !ReleaseTopology.precise(source)
                    || !ReleaseTopology.precise(target) || source.equals(target) || !refs.add(ref)) {
                throw new ValidationException(GraphErrorCode.TOPOLOGY_REFERENCE_INVALID);
            }
            nodes.add(source);
            nodes.add(target);
            edges.add(Map.of("ref", ref, "source", source, "target", target));
        }
        var digest = ReleaseTopology.digest(edges, json);
        if (!expectedDigest.equals(digest)) {
            throw new ValidationException(GraphErrorCode.SNAPSHOT_DIGEST_MISMATCH);
        }
        return new ReleaseTopology.Publication(sequence, epoch, digest, List.copyOf(nodes), List.copyOf(edges));
    }

    private static long integer(JsonNode field, long max) {
        if (!field.isIntegralNumber() || !field.canConvertToLong() || field.asLong() < 1 || field.asLong() > max) {
            throw invalidInput();
        }
        return field.asLong();
    }

    private static int count(JsonNode field) {
        if (!field.isIntegralNumber() || !field.canConvertToInt() || field.asInt() < 0) {
            throw invalidInput();
        }
        return field.asInt();
    }

    private static ValidationException invalidInput() {
        return new ValidationException(GraphErrorCode.STAGE_INPUT_INVALID);
    }

    record Receipt(String namespace, String batchSha256, ReleaseTopology.Receipt graph) {}
}
