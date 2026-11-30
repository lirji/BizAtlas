package bizatlas;

import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** 建设任务、质量复核和候选草稿共用窄的管理员入口。 */
@RestController
@RequestMapping("/api/v1/manage/content-tasks")
class ContentTaskApi {
    private final ContentTasks tasks;

    ContentTaskApi(ContentTasks tasks) { this.tasks = tasks; }

    @GetMapping
    List<ContentTasks.Task> tasks(Authentication user, @RequestParam(required = false) String workspace) {
        return tasks.list(user.getName(), workspace);
    }

    @PostMapping
    ContentTasks.Task create(Authentication user, @RequestParam(required = false) String workspace, @RequestBody ContentTasks.Input input) {
        return tasks.create(user.getName(), workspace, input);
    }

    @PostMapping("/{id}/generate")
    ContentTasks.Task generate(Authentication user, @RequestParam(required = false) String workspace, @PathVariable long id,
                               @RequestBody ContentTasks.Generate input) {
        return tasks.generate(user.getName(), workspace, id, input);
    }
}
