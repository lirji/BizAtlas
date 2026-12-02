package bizatlas.publication;

import java.util.List;

import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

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

    @PostMapping("/batches")
    List<ContentTasks.Task> createBatch(Authentication user, @RequestParam(required = false) String workspace,
                                        @RequestHeader("Idempotency-Key") String request, @RequestBody ContentTasks.Batch input) {
        return tasks.createBatch(user.getName(), workspace, request, input);
    }

    @GetMapping("/batches/{batch}")
    List<ContentTasks.Task> batch(Authentication user, @RequestParam(required = false) String workspace,
                                  @PathVariable String batch) {
        return tasks.readBatch(user.getName(), workspace, batch);
    }

    @PostMapping("/{id}/generate")
    ContentTasks.Task generate(Authentication user, @RequestParam(required = false) String workspace, @PathVariable long id,
                               @RequestBody ContentTasks.Generate input) {
        return tasks.generate(user.getName(), workspace, id, input);
    }

    @PostMapping("/{id}/complete")
    ContentTasks.Task complete(Authentication user, @RequestParam(required = false) String workspace, @PathVariable long id,
                               @RequestBody ContentTasks.Complete input) {
        return tasks.complete(user.getName(), workspace, id, input);
    }
}
