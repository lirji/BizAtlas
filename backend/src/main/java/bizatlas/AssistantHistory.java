package bizatlas;

import bizatlas.common.ApiError;

import static bizatlas.common.Rows.number;
import static bizatlas.common.Rows.string;

import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.util.*;
import java.util.stream.Collectors;

import static bizatlas.AssistantSessionMapper.*;
import static bizatlas.AtlasRead.*;

/** 会话按用户和空间保存。只有完成校验的回答入库，历史读取时复验每个精确引用。 */
@Service
class AssistantHistory {
    record Turn(String id, String question, BusinessAssistant.Answer answer, long elapsedMillis) {}
    record History(Session session, List<Turn> turns) {}
    record Create(String label) {}

    private final AssistantSessionMapper history;
    private final AtlasMapper atlas;
    private final PolicyFence fence;
    private final ObjectMapper json;

    AssistantHistory(AssistantSessionMapper history, AtlasMapper atlas, PolicyFence fence, ObjectMapper json) {
        this.history = history;
        this.atlas = atlas;
        this.fence = fence;
        this.json = json;
    }

    List<Session> list(String login, String workspace) {
        return fence.protect(epoch -> history.sessions(owner(login, workspace, null)));
    }

    Session create(String login, String workspace, Create input) {
        if (input == null || input.label() == null || input.label().isBlank() || input.label().strip().length() > 120) {
            throw ApiError.invalid("请输入 1 至 120 字的会话名称");
        }
        return fence.change(() -> {
            var owner = owner(login, workspace, UUID.randomUUID().toString());
            history.create(owner, input.label().strip());
            return require(owner);
        }, ignored -> false);
    }

    Session archive(String login, String workspace, String id) {
        return fence.change(() -> {
            var owner = owner(login, workspace, id);
            require(owner);
            history.archive(owner);
            return require(owner);
        }, ignored -> false);
    }

    List<String> earlier(String login, String workspace, String session) {
        if (session == null) return List.of();
        return fence.protect(epoch -> {
            var owner = owner(login, workspace, session);
            if (require(owner).archived()) throw ApiError.invalid("此会话已经归档");
            return history.earlier(owner).reversed().stream().map(q -> q.substring(0, Math.min(q.length(), 400))).toList();
        });
    }

    void save(String login, String workspace, String session, Turn turn) {
        if (session == null) return;
        fence.change(() -> {
            var owner = owner(login, workspace, session);
            if (Thread.currentThread().isInterrupted()) throw new java.util.concurrent.CancellationException();
            if (require(owner).archived()) throw ApiError.changed();
            if (turn.answer().snapshot() != atlas.epoch()) throw ApiError.changed();
            history.save(owner, new SavedTurn(turn.id(), turn.question(), json.writeValueAsString(turn.answer()), turn.elapsedMillis()));
            history.touch(owner);
            return true;
        }, ignored -> false);
    }

    History get(String login, String workspace, String id) {
        return fence.protect(epoch -> {
            var owner = owner(login, workspace, id);
            var session = require(owner);
            var byRelease = new HashMap<Long, Map<String, Long>>();
            var turns = history.turns(owner).reversed().stream().map(row -> {
                var original = json.readValue(row.answer(), BusinessAssistant.Answer.class);
                var answer = authorize(owner, epoch, byRelease, original);
                return new Turn(row.id(), row.question(), answer, row.elapsedMillis());
            }).toList();
            return new History(session, turns);
        });
    }

    private BusinessAssistant.Answer authorize(Owner owner, long epoch, Map<Long, Map<String, Long>> byRelease,
                                                BusinessAssistant.Answer answer) {
        if (answer.snapshot() == epoch) return answer;
        if (answer.knowledge().isEmpty()) return null;
        long release = answer.release().sequence();
        var current = byRelease.computeIfAbsent(release, key -> {
            var manifest = atlas.release(owner.space(), "EXPLORE", key);
            if (manifest == null) return Map.of();
            return atlas.cards(number(manifest, "id"), owner.space(), "EXPLORE", "").stream()
                    .collect(Collectors.toMap(r -> string(r, "id") + "@" + number(r, "version"), r -> number(r, "vid")));
        });
        var selected = new HashSet<Long>();
        for (var item : answer.knowledge()) {
            Long vid = current.get(item.ref().id() + "@" + item.ref().version());
            if (vid == null) return null;
            selected.add(vid);
        }
        if (atlas.exportEvidence(owner.space(), selected, Set.of()).stream().anyMatch(r -> {
            Object permit = r.get("permitted");
            return !Boolean.TRUE.equals(permit) && !(permit instanceof Number n && n.intValue() == 1);
        })) return null;
        return new BusinessAssistant.Answer(answer.status(), answer.reason(), answer.release(), answer.model(), answer.knowledge(),
                answer.findings(), answer.usage(), epoch, answer.modules());
    }

    private Owner owner(String login, String workspace, String session) {
        var access = fence.require(login, workspace);
        var account = atlas.account(login);
        if (account == null) throw ApiError.forbidden();
        return new Owner(access.id(), number(account, "id"), session == null ? null : DraftEditor.uuid(session));
    }

    private Session require(Owner owner) {
        var found = history.session(owner);
        if (found == null) throw ApiError.missing();
        return found;
    }
}
