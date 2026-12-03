package bizatlas.assistant;

import java.util.*;

import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import bizatlas.common.ApiError;
import bizatlas.identity.PolicyFence;
import bizatlas.knowledge.AtlasRead;

import static bizatlas.assistant.AssistantSessionMapper.Owner;
import static bizatlas.assistant.AssistantSessionMapper.SavedTurn;
import static bizatlas.common.RequestIds.requireResourceUuid;

/** 会话按用户和空间保存。只有完成校验的回答入库，历史读取时复验每个精确引用。 */
@Service
public class AssistantHistory {
    /** 会话结果只公开接口承诺的字段，持久化行可以独立演进。 */
    record Session(String id, String label, boolean archived) {
        static Session from(AssistantSessionMapper.Session row) {
            return new Session(row.id(), row.label(), row.archived());
        }
    }

    record Turn(String id, String question, BusinessAssistant.Answer answer, long elapsedMillis) {}
    record History(Session session, List<Turn> turns) {}
    record Create(String label) {}

    private final AssistantSessionMapper history;
    private final AtlasRead atlas;
    private final PolicyFence fence;
    private final ObjectMapper json;

    AssistantHistory(AssistantSessionMapper history, AtlasRead atlas, PolicyFence fence, ObjectMapper json) {
        this.history = history;
        this.atlas = atlas;
        this.fence = fence;
        this.json = json;
    }

    List<Session> list(String login, String workspace) {
        return fence.protect(epoch -> history.sessions(owner(login, workspace, null)).stream().map(Session::from).toList());
    }

    Session create(String login, String workspace, Create input) {
        if (input == null || input.label() == null || input.label().isBlank() || input.label().strip().length() > 120) {
            throw ApiError.invalid(AssistantErrorCode.INVALID_SESSION_TITLE);
        }
        return fence.change(() -> {
            var owner = owner(login, workspace, UUID.randomUUID().toString());
            history.create(owner, input.label().strip());
            return Session.from(require(owner));
        }, ignored -> false);
    }

    Session archive(String login, String workspace, String id) {
        return fence.change(() -> {
            var owner = owner(login, workspace, id);
            require(owner);
            history.archive(owner);
            return Session.from(require(owner));
        }, ignored -> false);
    }

    List<String> earlier(String login, String workspace, String session) {
        if (session == null) return List.of();
        return fence.protect(epoch -> {
            var owner = owner(login, workspace, session);
            if (require(owner).archived()) throw ApiError.invalid(AssistantErrorCode.SESSION_ARCHIVED);
            return history.earlier(owner).reversed().stream().map(q -> q.substring(0, Math.min(q.length(), 400))).toList();
        });
    }

    /** 只有请求仍有效、会话可写且回答对应当前策略修订时，才将回合和活动时间一起保存。 */
    void save(String login, String workspace, String session, Turn turn) {
        if (session == null) return;
        fence.change(() -> {
            var owner = owner(login, workspace, session);
            if (Thread.currentThread().isInterrupted()) throw new java.util.concurrent.CancellationException();
            if (require(owner).archived()) throw ApiError.changed();
            if (turn.answer().snapshot() != fence.epoch()) throw ApiError.changed();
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
            return new History(Session.from(session), turns);
        });
    }

    /**
     * 旧回答可能包含推导自多个条目的结论。策略更新后整答复核引用和来源，任一失效时仅保留问题。
     * 同一次会话读取按发行复用成员集合，避免逐回合重复查询。
     */
    private BusinessAssistant.Answer authorize(Owner owner, long epoch, Map<Long, Map<String, Long>> byRelease,
                                                BusinessAssistant.Answer answer) {
        if (answer.snapshot() == epoch) return answer;
        if (answer.knowledge().isEmpty()) return null;
        long release = answer.release().sequence();
        var current = byRelease.computeIfAbsent(release, key -> atlas.readableVersions(owner.space(), key));
        var selected = new HashSet<Long>();
        for (var item : answer.knowledge()) {
            Long vid = current.get(item.ref().id() + "@" + item.ref().version());
            if (vid == null) return null;
            selected.add(vid);
        }
        if (!atlas.canReadSources(owner.space(), selected)) return null;
        return new BusinessAssistant.Answer(answer.status(), answer.reason(), answer.release(), answer.model(), answer.knowledge(),
                answer.findings(), answer.usage(), epoch, answer.modules());
    }

    /** 工作台只能采用本账号已保存且仍可披露的知识缺口。 */
    public String savedGap(String login, String workspace, String session, String turnId, int index) {
        var turn = get(login, workspace, session).turns().stream().filter(row -> row.id().equals(turnId))
                .findFirst().orElseThrow(ApiError::missing);
        if (turn.answer() == null) throw ApiError.changed();
        var findings = turn.answer().findings();
        if (turn.answer().status() == BusinessAssistant.Result.NO_MATCH && index == 0) {
            return "未命中可用知识。用户问题 " + turn.question();
        }
        if (index < 0 || index >= findings.size() || findings.get(index).kind() != BusinessAssistant.Kind.GAP) {
            throw ApiError.missing();
        }
        return findings.get(index).text();
    }

    private Owner owner(String login, String workspace, String session) {
        var access = fence.require(login, workspace);
        var actor = fence.actor(login);
        return new Owner(access.id(), actor.id(), session == null ? null : requireResourceUuid(session));
    }

    private AssistantSessionMapper.Session require(Owner owner) {
        var found = history.session(owner);
        if (found == null) throw ApiError.missing();
        return found;
    }
}
