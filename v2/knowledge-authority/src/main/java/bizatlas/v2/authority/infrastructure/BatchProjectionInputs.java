package bizatlas.v2.authority.infrastructure;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.Map;

import org.springframework.stereotype.Component;

import bizatlas.contract.error.BusinessException;
import bizatlas.contract.error.SystemException;
import bizatlas.v2.authority.application.BatchReleaseRehearsal.InputDigest;
import bizatlas.v2.authority.application.BatchReleaseRehearsal.ProjectionInputs;
import bizatlas.v2.authority.application.MembershipRepository;
import bizatlas.v2.authority.domain.ExactKnowledge;
import bizatlas.v2.authority.domain.PublicationErrorCode;
import bizatlas.v2.authority.domain.ReferenceIllustration;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.ObjectWriter;
import tools.jackson.databind.SerializationFeature;

/** 在候选装配事务内复用既有权威读取，核对待投影输入并返回内容摘要。 */
@Component
class BatchProjectionInputs {
    private static final int PAGE_SIZE = 100;
    private static final int MAX_GRAPH_EDGES = 25_000;
    private static final int MAX_SEARCH_BYTES = 32 * 1024 * 1024;
    private final MembershipRepository knowledge;
    private final ObjectWriter ordered;

    BatchProjectionInputs(MembershipRepository knowledge, ObjectMapper json) {
        this.knowledge = knowledge;
        ordered = json.writer().with(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);
    }

    ProjectionInputs inspect(long release, JsonNode media) {
        return new ProjectionInputs(search(release), graph(release), media(release, media));
    }

    private InputDigest search(long release) {
        String after = null;
        int count = 0;
        long size = 0;
        var digest = sha256();
        while (true) {
            var rows = knowledge.searchRows(release, after, PAGE_SIZE);
            if (rows.isEmpty()) return finish(count, digest);
            for (var row : rows) {
                new ExactKnowledge(release, row.knowledgeId(), row.version());
                if (after != null && after.compareTo(row.knowledgeId()) >= 0
                        || row.inputSha256() == null || !row.inputSha256().matches("[a-f0-9]{64}")
                        || row.title() == null || row.indexedText() == null || row.truncated() == null) {
                    throw incomplete();
                }
                var canonical = ordered.writeValueAsBytes(Map.of(
                        "knowledgeId", row.knowledgeId(), "version", row.version(), "inputSha256", row.inputSha256(),
                        "title", row.title(), "indexedText", row.indexedText(), "truncated", row.truncated()));
                size += canonical.length + 1L;
                if (size > MAX_SEARCH_BYTES) throw incomplete();
                digest.update(canonical);
                digest.update((byte) '\n');
                after = row.knowledgeId();
                count++;
            }
        }
    }

    private InputDigest graph(long release) {
        ExactKnowledge after = null;
        var orderedEdges = new ArrayList<Map<String, String>>();
        while (true) {
            var rows = knowledge.graphRows(release, after, PAGE_SIZE);
            if (rows.isEmpty()) {
                return finish(orderedEdges.size(), sha256(ordered.writeValueAsBytes(orderedEdges)));
            }
            if (rows.size() + orderedEdges.size() > MAX_GRAPH_EDGES) throw incomplete();
            for (var row : rows) {
                after = ExactKnowledge.parseReference(release, row.ref());
                ExactKnowledge.parseReference(release, row.source());
                ExactKnowledge.parseReference(release, row.target());
                orderedEdges.add(Map.of("ref", row.ref(), "source", row.source(), "target", row.target()));
            }
        }
    }

    private InputDigest media(long release, JsonNode entries) {
        for (var entry : entries) {
            var exact = new ExactKnowledge(release, entry.path("knowledgeId").asString(""), entry.path("version").asLong(0));
            var media = new ReferenceIllustration(exact, entry.path("assetId").asString(""));
            if (!knowledge.isReferenceIllustration(media)) throw incomplete();
        }
        return finish(entries.size(), sha256(ordered.writeValueAsBytes(entries)));
    }

    private static MessageDigest sha256(byte[] bytes) {
        var digest = sha256();
        digest.update(bytes);
        return digest;
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException unavailable) {
            throw new SystemException(PublicationErrorCode.UNAVAILABLE, PublicationErrorCode.UNAVAILABLE.message(), unavailable);
        }
    }

    private static InputDigest finish(int count, MessageDigest digest) {
        return new InputDigest(count, HexFormat.of().formatHex(digest.digest()));
    }

    private static BusinessException incomplete() {
        return new BusinessException(PublicationErrorCode.INCOMPLETE);
    }
}
