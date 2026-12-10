package bizatlas.v2.authority.infrastructure;

import static bizatlas.v2.authority.domain.PublicationErrorCode.CONFLICT;
import static bizatlas.v2.authority.domain.PublicationErrorCode.INVALID_CONTENT;
import static bizatlas.v2.authority.domain.PublicationErrorCode.UNAVAILABLE;
import static java.nio.charset.StandardCharsets.UTF_8;

import java.net.URI;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.StringJoiner;
import java.util.function.ToIntFunction;

import bizatlas.contract.error.BusinessException;
import bizatlas.contract.error.SystemException;
import bizatlas.v2.authority.domain.ExactKnowledge;
import bizatlas.v2.authority.infrastructure.BatchKnowledgeMapper.CardInput;
import bizatlas.v2.authority.infrastructure.BatchKnowledgeMapper.ClaimInput;
import bizatlas.v2.authority.infrastructure.BatchKnowledgeMapper.EvidenceInput;
import bizatlas.v2.authority.infrastructure.BatchKnowledgeMapper.GeneratedId;
import bizatlas.v2.authority.infrastructure.BatchKnowledgeMapper.Term;
import bizatlas.v2.authority.infrastructure.BatchKnowledgeMapper.TermInput;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 安装已冻结批次的词表、来源及精确知识。发行事务另行绑定清单、指针与治理决定。 */
@Repository
class BatchKnowledgeMaterializer {
    private static final Set<String> FACETS = Set.of("topic", "domain", "terminal", "role", "mode", "industry");
    private static final Set<String> CARD_TYPES = Set.of("CAPABILITY", "SCENARIO", "FUNCTION", "RULE", "FLOW",
            "UX_PATTERN", "METRIC", "DOMAIN_MODEL", "ACCESS_PATTERN", "TECHNIQUE", "CHECK", "CASE");
    private static final Set<String> CANDIDATE_LEVELS = Set.of("E0", "E1");
    private static final Set<String> STANCES = Set.of("SUPPORTS", "CONTRADICTS", "CONTEXT");
    private static final String WITHDRAWN = "WITHDRAWN";
    private final BatchKnowledgeMapper mapper;
    private final ObjectMapper json;

    BatchKnowledgeMaterializer(BatchKnowledgeMapper mapper, ObjectMapper json) {
        this.mapper = mapper;
        this.json = json;
    }

    /**
     * 复用 V1 研究快照的精确标识、存储布局和正文摘要。调用方持有权威披露锁并校验已审摘要及前序发行，
     * 本操作只加入其本地事务。返回关系和编排所需的内部键，任何失败随外层事务整体回滚。
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Materialized materialize(long workspaceId, long authorId, long baseTaxonomyId, JsonNode reviewedPayload) {
        var taxonomy = taxonomy(baseTaxonomyId, reviewedPayload.path("taxonomy"), reviewedPayload.path("catalog"));
        long sequence = reviewedPayload.path("candidateRelease").asLong();
        Map<String, Long> sources = sources(workspaceId, sequence, reviewedPayload.path("sources"));
        var cards = new LinkedHashMap<String, CardRef>();
        var identities = new HashSet<String>();
        var input = reviewedPayload.path("cards");
        require(input.isArray());
        for (var entry : input) {
            String ref = text(entry, "ref");
            var exact = ExactKnowledge.parseReference(sequence, ref);
            require(identities.add(exact.knowledgeId()));
            cards.put(ref, card(workspaceId, authorId, taxonomy, sources, exact, entry));
        }
        return new Materialized(taxonomy.id(), Map.copyOf(cards), Map.copyOf(sources));
    }

    private Taxonomy taxonomy(long baseId, JsonNode candidate, JsonNode catalog) {
        String version = text(catalog, "version");
        Long existingId = mapper.taxonomyId(version);
        if (candidate.isNull() || candidate.isMissingNode()) {
            if (!Objects.equals(baseId, existingId)) throw new BusinessException(CONFLICT);
            return new Taxonomy(baseId, termIds(terms(baseId)));
        }
        require(candidate.isObject() && version.equals(text(candidate, "version")) && candidate.path("terms").isArray());
        Map<TermKey, Term> base = terms(baseId);
        var input = new LinkedHashMap<TermKey, TermInput>();
        for (var proposed : candidate.path("terms")) {
            String dimension = text(proposed, "dimension");
            var key = new TermKey(dimension, text(proposed, "code"));
            var prior = base.get(key);
            String label = text(proposed, "label");
            if (prior != null && label.equals(key.code())) label = prior.label();
            JsonNode definition = proposed.path("definition");
            require(definition.isTextual());
            String domain = proposed.has("domain") ? text(proposed, "domain") : null;
            List<String> aliases = stringList(proposed.path("aliases"));
            require(("term".equals(dimension) && domain != null)
                    || (FACETS.contains(dimension) && domain == null && aliases.isEmpty()));
            var term = new TermInput(dimension, key.code(), label, definition.asString(), domain, aliases);
            require(input.putIfAbsent(key, term) == null);
        }
        require(!input.isEmpty());
        if (existingId != null) return requireSameTaxonomy(existingId, input);
        long taxonomyId = insert(id -> mapper.insertTaxonomy(version, id));
        var ids = new LinkedHashMap<TermKey, Long>();
        // 术语必须引用同一版已登记的领域。分类分面先安装，避免依赖上传数组的顺序。
        input.forEach((key, term) -> {
            if (term.domain() == null) ids.put(key, insert(id -> mapper.insertTerm(taxonomyId, term, null, id)));
        });
        input.forEach((key, term) -> {
            if (term.domain() != null) {
                long domainId = requiredTerm(ids, new TermKey("domain", term.domain()));
                long termId = insert(id -> mapper.insertTerm(taxonomyId, term, domainId, id));
                ids.put(key, termId);
                aliases(term.aliases()).forEach((normalized, label) -> one(mapper.insertAlias(termId, normalized, label)));
            }
        });
        return new Taxonomy(taxonomyId, Map.copyOf(ids));
    }

    private Taxonomy requireSameTaxonomy(long taxonomyId, Map<TermKey, TermInput> input) {
        var saved = terms(taxonomyId);
        if (!saved.keySet().equals(input.keySet())) throw new BusinessException(CONFLICT);
        var savedAliases = new HashMap<Long, Map<String, String>>();
        mapper.aliases(taxonomyId).forEach(alias -> savedAliases.computeIfAbsent(alias.termId(), key -> new HashMap<>())
                .put(alias.normalizedAlias(), alias.label()));
        input.forEach((key, term) -> {
            var current = saved.get(key);
            if (!current.label().equals(term.label()) || !current.definition().equals(term.definition())
                    || !Objects.equals(current.domain(), term.domain())
                    || !savedAliases.getOrDefault(current.id(), Map.of()).equals(aliases(term.aliases()))) {
                throw new BusinessException(CONFLICT);
            }
        });
        return new Taxonomy(taxonomyId, termIds(saved));
    }

    private Map<TermKey, Term> terms(long taxonomyId) {
        var terms = new HashMap<TermKey, Term>();
        mapper.terms(taxonomyId).forEach(term -> terms.put(new TermKey(term.dimension(), term.code()), term));
        return terms;
    }

    private static Map<TermKey, Long> termIds(Map<TermKey, Term> terms) {
        var ids = new HashMap<TermKey, Long>();
        terms.forEach((key, term) -> ids.put(key, term.id()));
        return Map.copyOf(ids);
    }

    private static Map<String, String> aliases(List<String> input) {
        var normalized = new LinkedHashMap<String, String>();
        for (String label : input) {
            String key = Normalizer.normalize(label, Normalizer.Form.NFKC).strip().toLowerCase(Locale.ROOT);
            require(!key.isBlank() && key.length() <= 191 && label.length() <= 191);
            require(normalized.putIfAbsent(key, label) == null);
        }
        return normalized;
    }

    private Map<String, Long> sources(long workspaceId, long sequence, JsonNode input) {
        require(input.isObject());
        var sources = new LinkedHashMap<String, Long>();
        input.properties().forEach(field -> {
            String key = field.getKey();
            JsonNode metadata = field.getValue();
            require(key.startsWith("src.") && metadata.isObject());
            ExactKnowledge.parseReference(sequence, key + "@1");
            requirePublicSource(metadata);
            var existing = mapper.source(workspaceId, key);
            if (existing != null) {
                if (!json.readTree(existing.metadata()).equals(metadata)) throw new BusinessException(CONFLICT);
                if (!"ALLOWED".equals(existing.accessState())) throw new BusinessException(CONFLICT);
            }
            long id = existing == null
                    ? insert(generated -> mapper.insertSource(workspaceId, key, metadata.toString(), generated))
                    : existing.id();
            sources.put(key, id);
        });
        return sources;
    }

    private static void requirePublicSource(JsonNode metadata) {
        require("PUBLIC".equals(text(metadata, "access")) && "PARAPHRASE_LINK_ONLY".equals(text(metadata, "reuse")));
        try {
            var uri = URI.create(text(metadata, "url"));
            require("https".equals(uri.getScheme()) && uri.getHost() != null && uri.getRawUserInfo() == null);
        } catch (IllegalArgumentException invalid) {
            throw new BusinessException(INVALID_CONTENT, INVALID_CONTENT.message(), invalid);
        }
    }

    private CardRef card(long workspaceId, long authorId, Taxonomy taxonomy, Map<String, Long> sources,
                         ExactKnowledge exact, JsonNode entry) {
        var card = entry.path("card");
        var body = entry.path("body");
        var classification = card.path("classification");
        var claims = card.path("claims");
        String type = text(card, "type");
        require(body.isObject() && body.equals(card.path("body")) && classification.isObject() && claims.isArray()
                && "DRAFT".equals(text(card, "state")) && CARD_TYPES.contains(type)
                && exact.knowledgeId().equals(text(card, "id")) && card.path("version").isIntegralNumber()
                && card.path("version").canConvertToLong() && exact.version() == card.path("version").asLong());
        validateClaims(workspaceId, claims, sources);
        var item = mapper.item(workspaceId, exact.knowledgeId(), exact.version());
        byte[] digest = digest(card);
        long itemId;
        if (item == null) {
            require(exact.version() == 1);
            itemId = insert(id -> mapper.insertItem(workspaceId, exact.knowledgeId(), type, id));
        } else {
            if (!type.equals(item.type())) throw new BusinessException(CONFLICT);
            if (item.exactId() != null) {
                if (WITHDRAWN.equals(item.exactState()) || !MessageDigest.isEqual(item.exactDigest(), digest)) {
                    throw new BusinessException(CONFLICT);
                }
                return new CardRef(item.id(), item.exactId());
            }
            if (item.latestVersion() == null || exact.version() != item.latestVersion() + 1
                    || WITHDRAWN.equals(item.latestState())) throw new BusinessException(CONFLICT);
            itemId = item.id();
        }
        var input = new CardInput(itemId, exact.version(), taxonomy.id(), authorId, text(card, "title"),
                text(card, "summary"), text(card, "scope"), text(card, "owner"), body.toString(), classification.toString(),
                optionalJson(card.path("applicability")), optionalJson(card.path("generation")), digest);
        long versionId = insert(id -> mapper.insertCard(input, id));
        writeFacets(taxonomy, versionId, classification);
        var searchText = new StringJoiner(" ").add(input.summary());
        body.forEach(value -> searchText.add(value.isTextual() ? value.asString() : value.toString()));
        one(mapper.insertSearch(versionId, input.title(), searchText.toString(), digest));
        writeClaims(versionId, claims, sources);
        return new CardRef(itemId, versionId);
    }

    private void writeFacets(Taxonomy taxonomy, long versionId, JsonNode classification) {
        text(classification, "topic");
        text(classification, "domain");
        var facets = new LinkedHashMap<Long, Boolean>();
        for (var field : classification.properties()) {
            String dimension = "relatedDomains".equals(field.getKey()) ? "domain" : field.getKey();
            require(FACETS.contains(dimension));
            boolean primary = "domain".equals(field.getKey());
            List<String> values = field.getValue().isTextual()
                    ? List.of(field.getValue().asString()) : stringList(field.getValue());
            require(!values.isEmpty());
            for (String value : values) {
                long id = requiredTerm(taxonomy.terms(), new TermKey(dimension, value));
                require(facets.putIfAbsent(id, primary) == null);
            }
        }
        facets.forEach((id, primary) -> one(mapper.insertFacet(versionId, id, primary)));
    }

    private void validateClaims(long workspaceId, JsonNode claims, Map<String, Long> sources) {
        var keys = new HashSet<String>();
        for (var claim : claims) {
            String level = text(claim, "level");
            var evidence = claim.path("evidence");
            require(keys.add(text(claim, "id")) && CANDIDATE_LEVELS.contains(level)
                    && (evidence.isMissingNode() || evidence.isArray()));
            require(!"E1".equals(level) || evidence.valueStream().anyMatch(link -> "SUPPORTS".equals(link.path("stance").asString())));
            for (var link : evidence) {
                require(STANCES.contains(text(link, "stance")));
                sources.computeIfAbsent(text(link, "source"), sourceKey -> allowedSource(workspaceId, sourceKey));
            }
        }
    }

    private void writeClaims(long versionId, JsonNode claims, Map<String, Long> sources) {
        int position = 0;
        for (var claim : claims) {
            var input = new ClaimInput(versionId, text(claim, "id"), position++, text(claim, "kind"), text(claim, "text"),
                    text(claim, "level"));
            long claimId = insert(id -> mapper.insertClaim(input, id));
            int evidencePosition = 0;
            for (var link : claim.path("evidence")) {
                long source = sources.get(text(link, "source"));
                one(mapper.insertEvidence(claimId, new EvidenceInput(source, evidencePosition++, text(link, "locator"),
                        text(link, "stance"))));
            }
        }
    }

    private long allowedSource(long workspaceId, String sourceKey) {
        var existing = mapper.source(workspaceId, sourceKey);
        if (existing == null || !"ALLOWED".equals(existing.accessState())) throw new BusinessException(CONFLICT);
        requirePublicSource(json.readTree(existing.metadata()));
        return existing.id();
    }

    private static long requiredTerm(Map<TermKey, Long> terms, TermKey key) {
        Long id = terms.get(key);
        if (id == null) throw new BusinessException(INVALID_CONTENT);
        return id;
    }

    private static List<String> stringList(JsonNode value) {
        if (value.isMissingNode()) return List.of();
        require(value.isArray() && value.valueStream().allMatch(element -> element.isTextual() && !element.asString().isBlank()));
        return value.valueStream().map(JsonNode::asString).toList();
    }

    private static String text(JsonNode object, String key) {
        var value = object.path(key);
        require(value.isTextual() && !value.asString().isBlank());
        return value.asString();
    }

    private static String optionalJson(JsonNode node) {
        return node.isMissingNode() || node.isNull() ? null : node.toString();
    }

    private static byte[] digest(JsonNode card) {
        // 历史 content_sha 依据原始交换字段顺序计算。批次原件需按字节冻结，避免数据库 JSON 重排影响复用。
        try {
            return MessageDigest.getInstance("SHA-256").digest(card.toString().getBytes(UTF_8));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new SystemException(UNAVAILABLE, UNAVAILABLE.message(), unavailable);
        }
    }

    private static long insert(ToIntFunction<GeneratedId> operation) {
        var generated = new GeneratedId();
        one(operation.applyAsInt(generated));
        if (generated.getId() < 1) throw new BusinessException(CONFLICT);
        return generated.getId();
    }

    private static void one(int affected) {
        if (affected != 1) throw new BusinessException(CONFLICT);
    }

    private static void require(boolean passed) {
        if (!passed) throw new BusinessException(INVALID_CONTENT);
    }

    record Materialized(long taxonomyId, Map<String, CardRef> cards, Map<String, Long> sources) {}
    record CardRef(long itemId, long versionId) {}
    private record TermKey(String dimension, String code) {}
    private record Taxonomy(long id, Map<TermKey, Long> terms) {}
}
