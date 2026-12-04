package bizatlas.v2.authority.application;

import java.util.List;
import java.util.stream.Stream;

import bizatlas.v2.authority.domain.ExactKnowledge;
import bizatlas.v2.authority.domain.PublicationErrorCode;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** 团队发行把审核知识纳入同空间冻结目录，原发行的模块成员保持可回读。 */
final class TeamReleaseCatalog {
    private TeamReleaseCatalog() {}

    static List<ReadReviews.Module> options(JsonNode catalog, String topic) {
        return modules(catalog.path("topics").path(topic))
                .filter(module -> module.path("key").isTextual() && module.path("refs").isArray())
                .map(module -> new ReadReviews.Module(module.path("key").asText(), module.path("title").asText())).toList();
    }

    static String member(JsonNode catalog, String topic, ExactKnowledge exact) {
        String reference = exact.knowledgeId() + "@" + exact.version();
        return modules(catalog.path("topics").path(topic))
                .filter(module -> module.path("key").isTextual())
                .filter(module -> module.path("refs").valueStream().anyMatch(ref -> reference.equals(ref.asText())))
                .map(module -> module.path("key").asText()).findFirst().orElse(null);
    }

    static String include(JsonNode catalog, String topic, String moduleKey, ExactKnowledge exact) {
        var selected = modules(catalog.path("topics").path(topic))
                .filter(module -> moduleKey.equals(module.path("key").asText()) && module.path("refs").isArray())
                .findFirst().orElseThrow(() -> new PublishReview.Rejected(PublicationErrorCode.CONFLICT));
        String prefix = exact.knowledgeId() + "@";
        for (var module : catalog.path("topics").valueStream().flatMap(TeamReleaseCatalog::modules).toList()) {
            if (!(module.path("refs") instanceof ArrayNode existing)) continue;
            var retained = existing.valueStream().filter(ref -> !ref.asText().startsWith(prefix)).toList();
            if (retained.size() != existing.size()) {
                ((ObjectNode) module).putArray("refs").addAll(retained);
            }
        }
        ((ArrayNode) selected.path("refs")).add(prefix + exact.version());
        return catalog.toString();
    }

    private static Stream<JsonNode> modules(JsonNode topic) {
        return topic.path("moduleGroups").valueStream().flatMap(group -> group.path("modules").valueStream());
    }

}
