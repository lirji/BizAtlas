package bizatlas.assistant;

import static bizatlas.common.RequestIds.requireResourceUuid;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;
import java.util.concurrent.TimeUnit;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

/** 助手入口复用同源会话、CSRF 和统一问题响应。 */
@RestController
@RequestMapping("/api/v1/assistant")
class AssistantApi {
    record ProbeRequest(Boolean allowExternal) {}
    private final BusinessAssistant assistant;

    private final AssistantHistory history;
    private final AssistantStreams streams;

    AssistantApi(BusinessAssistant assistant, AssistantHistory history, AssistantStreams streams) {
        this.assistant = assistant;
        this.history = history;
        this.streams = streams;
    }

    @GetMapping("/model")
    AssistantModel.Status status(Authentication user, HttpServletRequest request) {
        return assistant.status(user.getName(), request);
    }

    @PostMapping("/model/check")
    BusinessAssistant.Probe check(Authentication user, HttpServletRequest request, @RequestBody ProbeRequest input) {
        return assistant.probe(user.getName(), request, input != null && Boolean.TRUE.equals(input.allowExternal()));
    }

    @PostMapping("/exports")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void validateDownload(Authentication user, HttpServletRequest request, @RequestBody BusinessAssistant.Export input) {
        assistant.verifyExport(user.getName(), request, input);
    }

    @PostMapping("/answers")
    BusinessAssistant.Answer answer(Authentication user, HttpServletRequest request, @RequestBody BusinessAssistant.Question input) {
        return assistant.ask(user.getName(), request, input);
    }

    @GetMapping("/sessions")
    List<AssistantSessionMapper.Session> sessions(Authentication user, @RequestParam(required = false) String workspace) {
        return history.list(user.getName(), workspace);
    }

    @PostMapping("/sessions")
    AssistantSessionMapper.Session create(Authentication user, @RequestParam(required = false) String workspace,
                                          @RequestBody AssistantHistory.Create input) {
        return history.create(user.getName(), workspace, input);
    }

    @GetMapping("/sessions/{id}")
    AssistantHistory.History session(Authentication user, @RequestParam(required = false) String workspace, @PathVariable String id) {
        return history.get(user.getName(), workspace, id);
    }

    @PostMapping("/sessions/{id}/archive")
    AssistantSessionMapper.Session archive(Authentication user, @RequestParam(required = false) String workspace, @PathVariable String id) {
        return history.archive(user.getName(), workspace, id);
    }

    @PostMapping(value = "/streams/{stream}", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter stream(Authentication user, HttpServletRequest request, @PathVariable String stream,
                      @RequestParam(required = false) String session, @RequestParam(required = false) String workspace,
                      @RequestBody BusinessAssistant.Question input) {
        String login = user.getName();
        String id = requireResourceUuid(stream);
        var earlier = history.earlier(login, workspace, session);
        return streams.begin(login, id, events -> {
            long start = System.nanoTime();
            var answer = assistant.ask(login, request, input, events, earlier);
            long millis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            var turn = new AssistantHistory.Turn(id, input.question(), answer, millis);
            history.save(login, workspace, session, turn);
            events.accept("answer", turn);
        });
    }

    @PostMapping("/streams/{stream}/stop")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void stop(Authentication user, @PathVariable String stream) {
        streams.stop(user.getName(), requireResourceUuid(stream));
    }
}
