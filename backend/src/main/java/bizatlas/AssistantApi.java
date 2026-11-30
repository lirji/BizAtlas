package bizatlas;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

/** 助手入口复用同源会话、CSRF 和统一问题响应。 */
@RestController
@RequestMapping("/api/v1/assistant")
class AssistantApi {
    record ProbeRequest(Boolean allowExternal) {}
    private final BusinessAssistant assistant;

    AssistantApi(BusinessAssistant assistant) { this.assistant = assistant; }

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
}
