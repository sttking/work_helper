package com.daquv.quviagent.store;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.PageRequest;

/**
 * 끝난 사람의 턴 — 그 턴들을 읽는 일(Prospector·Starter Question 수확)이 Universe 마다 훑는다. 시각은 UTC 벽시계다. 사람
 * 없이 도는 일이 연 대화({@link SessionStore#unlist})의 턴은 없다 — 사람이 물은 것이 아니다.
 */
public final class FinishedTurns {

    // 저장된 자리가 없는 Universe 는 처음부터 훑는다 — NULL 을 빼는 조건을 질의마다 따로 두지 않으려는 하한이다.
    private static final LocalDateTime BEGINNING = LocalDateTime.of(1970, 1, 1, 0, 0);

    private final QuringSessionRepository sessions;
    private final QuringWorkflowRepository workflows;

    FinishedTurns(QuringSessionRepository sessions, QuringWorkflowRepository workflows) {
        this.sessions = sessions;
        this.workflows = workflows;
    }

    /** @param userId 턴을 일으킨 사람 */
    public record Turn(String workflowId, String sessionId, String userId, LocalDateTime startedAt,
                       LocalDateTime endedAt) {
    }

    /**
     * 끝난 턴 하나 — 어떻게 끝났든.
     *
     * @param status        {@code completed | interrupted | failed}
     * @param retracted     물러났다 — 통째로든 질문만 남기고든
     * @param starterRating 그 턴에 남은 시작 질문 평가(JSON). 없으면 null
     */
    public record Ended(String workflowId, String sessionId, String userId, String status, LocalDateTime startedAt,
                        boolean retracted, String starterRating) {
    }

    /** 그 Universe 에서 {@code after} 뒤에 끝난 사람의 턴, 시작한 차례대로 — 지워지지 않은 대화의 맨 위 에이전트 턴. */
    public List<Ended> endedSince(long universeId, LocalDateTime after) {
        return workflows.endedTurns(universeId, after).stream()
                .map(r -> new Ended((String) r[0], (String) r[1], (String) r[2], (String) r[3], (LocalDateTime) r[4],
                        r[5] != null, (String) r[6]))
                .toList();
    }

    /**
     * 사람의 끝난 턴 하나 — 트리거가 연 턴은 들지 않는다.
     *
     * @param universeId    그 대화가 선 Universe. 어느 Universe 에도 서지 않았으면 null
     * @param status        {@code completed | interrupted | failed | error}
     * @param analysisIntent 남은 analysis intent. 없으면 null
     * @param starterRating 남은 시작 질문 평가(JSON). 없으면 null
     * @param room          사람의 방에서 부른 턴이다 — 역할로는 열리지 않는다
     */
    public record PersonTurn(String workflowId, String sessionId, String userId, Long universeId, String status,
                             LocalDateTime startedAt, LocalDateTime endedAt, String analysisIntent,
                             String starterRating, boolean room) {
    }

    /** 지워지지 않은, 목록에 서는 대화의 물러나지 않은 맨 위 에이전트 턴이 끝났고 사람이 일으켰으며 트리거가 열지 않았으면 그 턴. */
    public Optional<PersonTurn> personTurn(String workflowId) {
        return workflows.personTurn(workflowId).stream().findFirst().map(FinishedTurns::personTurnOf);
    }

    /**
     * 그 Universe 에서 {@code (after, upTo]} 에 끝난 사람의 턴, 끝난 차례대로 — {@link #personTurn} 의 턴만.
     *
     * @param statuses 들일 끝 상태
     */
    public List<PersonTurn> personTurnsInUniverse(long universeId, Collection<String> statuses, LocalDateTime after,
                                                  LocalDateTime upTo, int limit) {
        return workflows.personTurnsInUniverse(universeId, statuses, after == null ? BEGINNING : after, upTo,
                PageRequest.of(0, Math.max(1, limit))).stream().map(FinishedTurns::personTurnOf).toList();
    }

    /** 그 사람이 일으켜 {@code (after, upTo]} 에 끝난 턴, 끝난 차례대로 — 어느 Universe 이든, {@link #personTurn} 의 턴만. */
    public List<PersonTurn> personTurnsOf(String userId, Collection<String> statuses, LocalDateTime after,
                                          LocalDateTime upTo, int limit) {
        return workflows.personTurnsOf(userId, statuses, after == null ? BEGINNING : after, upTo,
                PageRequest.of(0, Math.max(1, limit))).stream().map(FinishedTurns::personTurnOf).toList();
    }

    /**
     * 턴 하나가 어떻게 됐는가 — 누가 열었든.
     *
     * @param status  {@code running | completed | interrupted | failed | error}
     * @param endedAt 끝난 때. 도는 중이면 null
     * @param cutOff  서버가 죽거나 다시 떠서 끊겼다 — 사람이 멈춘 턴은 아니다
     */
    public record Ending(String status, LocalDateTime endedAt, boolean cutOff) {
    }

    /** 그런 턴이 없으면 빈 값. */
    public Optional<Ending> ending(String workflowId) {
        return workflows.findById(workflowId).map(w -> new Ending(w.getWorkflowStatus(), w.getWorkflowEnd(),
                SubSessionStore.cutOff(w)));
    }

    /** 서버가 멈춰 끊긴 그 턴을 앱이 이어 연 턴 — 바로 다음 턴이 그것이 아니면 빈 값. */
    public Optional<String> continuationOf(String workflowId) {
        return workflows.findById(workflowId)
                .flatMap(w -> workflows.runsAfter(w.getSessionId(), w.getWorkflowSeq(), PageRequest.of(0, 1)).stream()
                        .findFirst())
                .filter(next -> SubSessionStore.STARTED_BY_RESTART.equals(next.getStartedBy()))
                .map(QuringWorkflow::getWorkflowId);
    }

    private static PersonTurn personTurnOf(Object[] r) {
        return new PersonTurn((String) r[0], (String) r[1], (String) r[2], (Long) r[3], (String) r[4],
                (LocalDateTime) r[5], (LocalDateTime) r[6], (String) r[7], (String) r[8], r[9] != null);
    }

    public List<Long> universes() {
        return sessions.universesInUse();
    }

    /**
     * 그 Universe 에서 {@code after} 뒤에 끝난 턴 — 지워지지 않은 대화의, 물러나지 않은 맨 위 에이전트 턴 가운데 일으킨 사람이 있는 것.
     *
     * @param after null 이면 처음부터
     */
    public List<Turn> endedAfter(long universeId, LocalDateTime after) {
        return workflows.finishedTurns(universeId, after == null ? BEGINNING : after).stream()
                .map(r -> new Turn((String) r[0], (String) r[1], (String) r[2], (LocalDateTime) r[3],
                        (LocalDateTime) r[4]))
                .toList();
    }
}
