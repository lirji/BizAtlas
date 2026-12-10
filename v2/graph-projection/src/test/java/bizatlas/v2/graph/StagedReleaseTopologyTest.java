package bizatlas.v2.graph;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.ObjectMapper;

import bizatlas.contract.error.ValidationException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class StagedReleaseTopologyTest {
    private static final String APPROVED = "a".repeat(64);
    private static final String ISOLATED = "batch-rehearsal-r82";
    private static final String LOOPBACK = "bolt://127.0.0.1:35217";
    private static final Map<String, String> EDGE = Map.of("ref", "rel.part@1", "source", "card.src@2", "target", "card.dest@1");
    private final ObjectMapper json = new ObjectMapper();

    @TempDir
    Path temporary;

    @Test
    void verifiesBatchAndTopologyDigestsAgainstProjectorRules() throws IOException {
        var rows = List.of(EDGE);
        String digest = ReleaseTopology.digest(rows, json);
        var artifact = artifact(rows, digest);
        var result = StagedReleaseTopology.read(artifact, APPROVED, json);
        assertEquals(82, result.sequence());
        assertEquals(81, result.epoch());
        assertEquals(digest, result.digest());
        assertEquals(List.of("card.src@2", "card.dest@1"), result.nodes());
        assertEquals(rows, result.edges());
        assertEquals(GraphErrorCode.STAGE_INPUT_INVALID, assertThrows(ValidationException.class,
                () -> StagedReleaseTopology.read(artifact, "b".repeat(64), json)).error());
    }

    @Test
    void rejectsTamperingAndRepeatedExactReferences() throws IOException {
        var rows = List.of(EDGE);
        var tampered = artifact(rows, "0".repeat(64));
        assertEquals(GraphErrorCode.SNAPSHOT_DIGEST_MISMATCH, assertThrows(ValidationException.class,
                () -> StagedReleaseTopology.read(tampered, APPROVED, json)).error());
        var duplicates = List.of(EDGE, EDGE);
        var duplicated = artifact(duplicates, ReleaseTopology.digest(duplicates, json));
        assertEquals(GraphErrorCode.TOPOLOGY_REFERENCE_INVALID, assertThrows(ValidationException.class,
                () -> StagedReleaseTopology.read(duplicated, APPROVED, json)).error());
    }

    @Test
    void refusesSharedTargetsBeforeConnecting() {
        assertEquals(35217, StagedReleaseTopology.target(ISOLATED, LOOPBACK).getPort());
        for (String namespace : List.of("daily", "reference", "formal", "acceptance")) {
            assertEquals(GraphErrorCode.STAGE_TARGET_INVALID, assertThrows(ValidationException.class,
                    () -> StagedReleaseTopology.target(namespace, LOOPBACK)).error());
        }
        for (String endpoint : List.of("neo4j://127.0.0.1:35217", "bolt://localhost:35217",
                "bolt://127.0.0.1:35217/neo4j", "bolt://127.0.0.1:35217?namespace=daily", "bolt://127.0.0.1")) {
            assertEquals(GraphErrorCode.STAGE_TARGET_INVALID, assertThrows(ValidationException.class,
                    () -> StagedReleaseTopology.target(ISOLATED, endpoint)).error());
        }
    }

    private Path artifact(List<Map<String, String>> rows, String graphDigest) throws IOException {
        var path = Files.createTempFile(temporary, "batch-", ".json");
        Files.write(path, json.writeValueAsBytes(Map.of(
                "sha256", APPROVED, "candidateRelease", 82, "basePolicyEpoch", 81, "graphEdges", rows,
                "projectionInputs", Map.of("graph", Map.of("count", rows.size(), "sha256", graphDigest)))));
        return path;
    }
}
