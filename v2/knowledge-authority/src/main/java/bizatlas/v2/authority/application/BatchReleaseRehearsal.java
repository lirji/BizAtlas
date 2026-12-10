package bizatlas.v2.authority.application;

import java.util.List;

import bizatlas.v2.authority.application.GovernanceRepository.Administrator;
import bizatlas.v2.authority.application.MembershipRepository.GraphEdge;
import bizatlas.v2.authority.application.MembershipRepository.SearchRow;
import tools.jackson.databind.JsonNode;

/** 在调用方的回滚事务内，以真实权威约束安装并核对候选清单。 */
public interface BatchReleaseRehearsal {
    Assembly assemble(Administrator publisher, long base, long candidate, JsonNode payload, boolean includeInputs);

    record Counts(long cards, long relations, long collections) {}
    record InputDigest(int count, String sha256) {}
    record ProjectionInputs(InputDigest search, InputDigest graph, InputDigest media) {}
    record Assembly(Counts counts, ProjectionInputs inputs, List<SearchRow> searchRows, List<GraphEdge> graphEdges) {}
}
