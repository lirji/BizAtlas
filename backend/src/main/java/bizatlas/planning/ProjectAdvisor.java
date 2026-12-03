package bizatlas.planning;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import bizatlas.catalog.BusinessVocabulary;
import bizatlas.knowledge.AtlasRead;
import bizatlas.projectcontext.ProjectContext;
import bizatlas.projectcontext.ProjectRecommendations;
import bizatlas.projectcontext.ProjectRecommendations.Advice;
import bizatlas.projectcontext.ProjectRecommendations.Evidence;
import bizatlas.projectcontext.ProjectRecommendations.Member;
import bizatlas.projectcontext.ProjectRecommendations.Module;
import bizatlas.projectcontext.ProjectRecommendations.Reference;
import bizatlas.projectcontext.ProjectRecommendations.Requirement;

import static bizatlas.common.JsonFields.fields;
import static bizatlas.common.JsonFields.textField;
import static bizatlas.common.Rows.number;
import static bizatlas.common.Rows.string;

/** 将 V1 当前授权的精确发行转换为共享推荐输入，保留冻结目录与关系的次序。 */
final class ProjectAdvisor {
    private static final String REQUIRES = "REQUIRES";

    private ProjectAdvisor() {}

    /** 对已固定的 V1 可读发行运行与 V2 共用的确定性规则。 */
    static Advice recommend(AtlasRead.View view, long release, ProjectContext brief) {
        return ProjectRecommendations.recommend(release, brief, modules(view), requirements(view), BusinessVocabulary::aliases);
    }

    private static List<Module> modules(AtlasRead.View view) {
        var modules = new ArrayList<Module>();
        for (var topic : fields(view.catalog().path("topics"))) {
            for (var group : topic.getValue().path("moduleGroups")) {
                for (var module : group.path("modules")) {
                    var members = new ArrayList<Member>();
                    for (var ref : module.path("refs")) {
                        var member = view.byExactRef(ref.asText());
                        if (member != null) members.add(new Member(evidence(view, member), string(member, "type")));
                    }
                    if (!members.isEmpty()) {
                        var gaps = new ArrayList<String>();
                        module.path("gaps").forEach(gap -> gaps.add(gap.asText()));
                        modules.add(new Module(topic.getKey(), textField(module, "key"), textField(module, "title"),
                                module.path("definition").asText(""), members, gaps));
                    }
                }
            }
        }
        return modules;
    }

    private static List<Requirement> requirements(AtlasRead.View view) {
        var requirements = new ArrayList<Requirement>();
        for (var edge : view.edges()) {
            if (!REQUIRES.equals(edge.get("type"))) continue;
            var source = view.versionRecord(number(edge, "sourceVid"));
            var target = view.versionRecord(number(edge, "targetVid"));
            if (source == null || target == null) continue;
            Object conditions = edge.get("conditions") == null ? null : view.decode(edge.get("conditions"));
            requirements.add(new Requirement(evidence(view, source), evidence(view, target), string(edge, "reason"),
                    string(edge, "strength"), conditions));
        }
        return requirements;
    }

    private static Evidence evidence(AtlasRead.View view, Map<String, Object> card) {
        var ref = view.ref(card);
        return new Evidence(new Reference(ref.workspace(), ref.id(), ref.version()), string(card, "title"));
    }
}
