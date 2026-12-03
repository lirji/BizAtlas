package bizatlas.planning;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import bizatlas.projectcontext.ProjectContext;
import bizatlas.projectcontext.ProjectRecommendations.Advice;

/** 系统规划使用现有会话和 CSRF。历史修订与导出按原项目重新核验。 */
@RestController
@RequestMapping("/api/v1/projects")
class ProjectPlanApi {
    private final ProjectPlans plans;

    ProjectPlanApi(ProjectPlans plans) { this.plans = plans; }

    @GetMapping
    List<ProjectPlans.Row> list(Authentication user, @RequestParam(required = false) String workspace) {
        return plans.list(user.getName(), workspace);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    ProjectPlans.Plan create(Authentication user, @RequestParam(required = false) String workspace,
                             @RequestHeader("Idempotency-Key") String request, @RequestBody ProjectPlans.Create input) {
        return plans.create(user.getName(), workspace, request, input);
    }

    @PostMapping("/recommendations")
    Advice recommend(Authentication user, @RequestParam(required = false) String workspace,
                                    @RequestBody ProjectPlans.Recommend input) {
        return plans.recommend(user.getName(), workspace, input);
    }

    @GetMapping("/{key}")
    ProjectPlans.Plan read(Authentication user, @RequestParam(required = false) String workspace,
                           @PathVariable String key, @RequestParam(required = false) Integer revision) {
        return plans.read(user.getName(), workspace, key, revision, false);
    }

    @PostMapping("/{key}/choices")
    ProjectPlans.Plan save(Authentication user, @RequestParam(required = false) String workspace, @PathVariable String key,
                           @RequestHeader("If-Match") int revision, @RequestHeader("Idempotency-Key") String request,
                           @RequestBody ProjectContext input) {
        return plans.save(user.getName(), workspace, key, revision, request, input);
    }

    @GetMapping("/{key}/export")
    ProjectPlans.Plan export(Authentication user, @RequestParam(required = false) String workspace,
                             @PathVariable String key, @RequestParam int revision) {
        return plans.read(user.getName(), workspace, key, revision, true);
    }
}
