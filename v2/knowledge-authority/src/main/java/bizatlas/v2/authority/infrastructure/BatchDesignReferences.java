package bizatlas.v2.authority.infrastructure;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import bizatlas.contract.error.BusinessException;
import bizatlas.v2.authority.domain.PublicationErrorCode;
import tools.jackson.databind.JsonNode;

/** 目录、菜单、研读材料和媒体清单必须引用本次实际选中的版本。 */
final class BatchDesignReferences {
    private BatchDesignReferences() {}

    static void validate(JsonNode catalog, JsonNode design, JsonNode media, Set<String> cards, Set<String> packs) {
        var modules = modules(catalog, cards, packs);
        for (String section : Set.of("reading", "structured", "calculations")) {
            checkKeys(design.path(section), cards);
        }
        var menus = design.path("menus");
        if (!menus.isMissingNode()) {
            require(menus.isArray());
            for (var menu : menus) {
                require(modules.contains(menu.path("module").asString("")));
                require(menu.path("entries").isArray());
                menu.path("entries").forEach(entry -> require(cards.contains(entry.path("ref").asString(""))));
            }
        }
        var teaching = design.path("teaching");
        for (String section : Set.of("flows", "retained", "presentations")) {
            checkKeys(teaching.path(section), cards);
        }
        checkKeys(teaching.path("modules"), modules);
        checkKeys(teaching.path("completeness"), modules);
        checkMedia(design.path("reading"), media);
    }

    private static Set<String> modules(JsonNode catalog, Set<String> cards, Set<String> packs) {
        var modules = new HashSet<String>();
        catalog.path("topics").properties().forEach(topic -> {
            var domains = topic.getValue().path("domains");
            require(domains.isObject());
            domains.properties().forEach(domain -> {
                var groups = domain.getValue().path("groups");
                require(groups.isArray());
                groups.forEach(node -> capability(node, cards, 1));
            });
            var groups = topic.getValue().path("moduleGroups");
            require(groups.isMissingNode() || groups.isArray());
            groups.forEach(group -> {
                require(group.path("modules").isArray());
                for (var module : group.path("modules")) {
                    String key = module.path("key").asString("");
                    require(key.startsWith("module." + topic.getKey() + ".") && modules.add(key)
                            && domains.has(module.path("domain").asString("")));
                    var refs = module.path("refs");
                    require(refs.isArray());
                    var unique = new HashSet<String>();
                    refs.forEach(ref -> require(unique.add(ref.asString("")) && cards.contains(ref.asString(""))));
                    var pack = module.path("researchPack");
                    require(pack.isMissingNode() || packs.contains(pack.asString("")));
                }
            });
        });
        return modules;
    }

    private static void capability(JsonNode node, Set<String> cards, int depth) {
        require(depth <= 3 && node.has("children") && node.path("children").isArray());
        String status = node.path("status").asString("");
        if ("CANDIDATE".equals(status)) {
            require(cards.contains(node.path("ref").asString("")));
        } else {
            require("PLANNED".equals(status) && !node.has("ref"));
        }
        node.path("children").forEach(child -> capability(child, cards, depth + 1));
    }

    private static void checkKeys(JsonNode entries, Set<String> scope) {
        if (entries.isMissingNode()) return;
        require(entries.isObject());
        entries.properties().forEach(entry -> require(scope.contains(entry.getKey())));
    }

    /** 装配验证媒体身份与原图用途。对象内容摘要仍需由 Resource 投影独立回验。 */
    private static void checkMedia(JsonNode reading, JsonNode media) {
        Map<String, String> illustrations = new HashMap<>();
        reading.properties().forEach(entry -> {
            var image = entry.getValue().path("example").path("illustration");
            if (!image.isMissingNode()) {
                String asset = image.path("assetId").asString("");
                require(!asset.isBlank() && "ORIGINAL".equals(image.path("provenance").asString(""))
                        && "AUTHORIZED_RESEARCH".equals(image.path("reuse").asString("")));
                illustrations.put(entry.getKey(), asset);
            }
        });
        require(media.isArray());
        for (var entry : media) {
            String ref = entry.path("knowledgeId").asString("") + "@" + entry.path("version").asString("");
            String asset = illustrations.remove(ref);
            require(asset != null && asset.equals(entry.path("assetId").asString("")));
        }
        require(illustrations.isEmpty());
    }

    private static void require(boolean valid) {
        if (!valid) throw new BusinessException(PublicationErrorCode.INVALID_CONTENT);
    }
}
