package com.daquv.quviagent.session;

import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Predicate;

import com.daquv.quviagent.adapter.TurnNotStarted;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.store.SessionMergeBlocks;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.store.SessionTitles;
import com.daquv.quviagent.store.SessionWaitStore;
import lombok.extern.slf4j.Slf4j;

/**
 * Conversation Trigger 가 주인의 이름으로 여는 대화 — 주인이 새 대화를 열고 첫 말을 친 것과 같은 길이다: 주인의 목록에 서고, 주인의
 * 계정 기본 모델·effort 로 열리며, 턴은 주인의 지금 계정과 권한으로 돈다. 턴이 묻거나 쓰기 확인을 청하면 주인의 답을 기다린다. 다른
 * 점은 하나 — 그 턴은 트리거가 연 턴으로 적혀, 끝난 사람의 턴을 읽는 일에 들지 않는다. 기본 채팅을 끈 주인에게는 그 답이 확인할 메시지에 서고,
 * 켠 주인에게는 에이전트가 {@code CallHuman} 으로 한 말만 기본 채팅에 선다.
 */
@Slf4j
public final class TriggerTurns {

    private final SessionService sessions;
    private final SessionStore store;
    private final SessionWaitStore waits;
    private volatile Predicate<String> toBeContinued = sessionId -> false;

    private final SessionMergeBlocks mergeBlocks;
    private final SystemWords words;

    TriggerTurns(SessionService sessions, SessionStore store, SessionWaitStore waits, SessionMergeBlocks mergeBlocks,
                 SystemWords words) {
        this.sessions = sessions;
        this.store = store;
        this.waits = waits;
        this.mergeBlocks = mergeBlocks;
        this.words = words;
    }

    /**
     * 머지 차단을 켠 트리거의 대화 — 턴을 열기 전에 부른다. 끄는 일은 없다.
     *
     * @throws NotOpened 켜지 못했을 때
     */
    public void block(String sessionId) {
        try {
            mergeBlocks.set(sessionId, true);
        } catch (RuntimeException e) {
            throw new NotOpened(e);
        }
    }

    /** 끊긴 턴을 앱이 곧 이어 갈 대화인가 — 그동안은 다음 턴을 받지 않는다. */
    void toBeContinued(Predicate<String> toBeContinued) {
        this.toBeContinued = toBeContinued;
    }

    public record Started(String sessionId, String workflowId) {
    }

    /**
     * 대화를 열 수 없거나 턴이 서지 못했다 — 대화는 남지 않는다.
     *
     * @see #code() 대화 API 의 오류 코드({@code auth.accountUnavailable}·{@code universe.notYours}·
     *      {@code session.universeChanged}·프리셋·모델의 거절 등)
     */
    public static final class Refused extends RuntimeException {
        private final String code;

        public Refused(String code, String message) {
            super(message);
            this.code = code;
        }

        public String code() {
            return code;
        }

        /** 주인 자신의 자격(계정·Universe)이 막았다 — 다른 거절은 대화를 열지 못한 실패다. */
        public boolean owners() {
            return "auth.accountUnavailable".equals(code) || "universe.notYours".equals(code)
                    || "session.universeChanged".equals(code);
        }

        /** 턴이 서기 전의 잠깐의 막힘이다 — 같은 말을 나중에 다시 보내면 설 수 있다. */
        public boolean passes() {
            return "session.sandboxUnavailable".equals(code);
        }
    }

    /** 거절이 아닌 실패인데 턴이 서지 않은 것이 확실하다 — 다시 열어도 두 번 돌지 않는다. 까닭은 {@link #getCause()} 다. */
    public static final class NotOpened extends RuntimeException {

        public NotOpened(Throwable cause) {
            super(cause.getMessage(), cause);
        }
    }

    public Started start(String owner, String ownerName, Long universeId, long triggerId, String title, String text) {
        return start(owner, ownerName, universeId, triggerId, title, text, null);
    }

    /**
     * @param ownerName  대화에 보일 주인의 이름. 모르면 null
     * @param universeId 대화가 설 Universe — 주인이 더는 닿지 않으면 거절한다. null 이면 주인의 기본 Universe
     * @param title      대화의 제목 — 첫 말이 덮지 않는다
     * @param orchestrator 트리거가 쥔 오케스트레이터. null 이면 배포의 기본이다(AGH-C16 2행)
     * @throws Refused   열 수 없거나 턴이 서지 못했을 때
     * @throws NotOpened 턴이 서기 전에 실패했을 때. 그 밖의 예외는 턴이 섰을 수도 있다
     */
    public Started start(String owner, String ownerName, Long universeId, long triggerId, String title, String text,
                         String orchestrator) {
        return start(owner, ownerName, universeId, triggerId, title, text, orchestrator, null, null);
    }

    /**
     * @param model  트리거가 쥔 모델(자체 루프는 등록 모델의 id). null 이면 고른 것이 없다
     * @param effort 트리거가 쥔 effort. null 이면 고른 것이 없다
     */
    public Started start(String owner, String ownerName, Long universeId, long triggerId, String title, String text,
                         String orchestrator, String model, String effort) {
        return start(owner, ownerName, universeId, triggerId, title, text, orchestrator, model, effort, false);
    }

    /** @param mergeBlocked 트리거의 머지 차단 — 켜져 있으면 첫 턴부터 차단된 대화로 연다 */
    public Started start(String owner, String ownerName, Long universeId, long triggerId, String title, String text,
                         String orchestrator, String model, String effort, boolean mergeBlocked) {
        return start(owner, ownerName, universeId, triggerId, title, text, orchestrator, model, effort, mergeBlocked,
                session -> {
                });
    }

    /** @param handingOver 말을 넘기기 바로 앞에서 대화의 id 를 받는다 — 던지면 턴을 열지 않고 {@link NotOpened} 다 */
    public Started start(String owner, String ownerName, Long universeId, long triggerId, String title, String text,
                         String orchestrator, String model, String effort, boolean mergeBlocked,
                         Consumer<String> handingOver) {
        String sessionId;
        try {
            sessionId = sessions.createUnattended(owner, ownerName, universeId, orchestrator, model, effort).id();
        } catch (SessionService.Rejected e) {
            throw new Refused(e.code(), e.getMessage());
        } catch (RuntimeException e) {
            throw new NotOpened(e);
        }
        // 걸어 둔 표시는 이 대화의 첫 턴이 꺼낸다 — 말을 보내기 전에 건다.
        store.stampNextTurn(sessionId, triggerId);
        boolean saying = false;
        try {
            if (mergeBlocked) {
                block(sessionId);
            }
            sessions.rename(sessionId, owner, title);
            saying = true;
            SessionService.Said said = sessions.sayAfter(sessionId, owner, text,
                    () -> handingOver.accept(sessionId));
            return new Started(sessionId, said.workflowId());
        } catch (RuntimeException e) {
            store.stampNextTurn(sessionId, null);
            forget(sessionId, owner);
            throw failure(e, saying);
        }
    }

    /** @param saying 말을 보내는 중이었다 — 그때는 {@link TurnNotStarted} 만이 턴이 서지 않았다는 말이다 */
    private static RuntimeException failure(RuntimeException e, boolean saying) {
        if (e instanceof SessionService.Rejected rejected) {
            return new Refused(rejected.code(), rejected.getMessage());
        }
        if (e instanceof TurnNotStarted) {
            return new NotOpened(e.getCause());
        }
        return saying || e instanceof NotOpened ? e : new NotOpened(e);
    }

    /** 트리거가 전에 연 대화가 지금 다음 턴을 받을 수 있는가. */
    public enum Reach {
        IDLE,
        /** 턴이 돈다 — 주인의 답이나 확인을 기다리는 턴도, 끊겨서 앱이 곧 이어 갈 턴도. */
        RUNNING,
        /** 주인이 지웠거나 나갔거나, 대화가 선 Universe 에 더는 닿지 않는다. */
        GONE
    }

    public Reach reach(String sessionId, String owner) {
        SessionStore.SessionInfo found = sessions.find(sessionId, owner).orElse(null);
        Long universe = found == null ? null : sessions.universe(sessionId);
        if (found == null || universe != null && !sessions.universesOf(owner).contains(universe)) {
            return Reach.GONE;
        }
        return "idle".equals(found.state()) && !toBeContinued.test(sessionId) ? Reach.IDLE : Reach.RUNNING;
    }

    /** 그 대화의 끊긴 턴을 앱이 곧 이어 가는가. */
    public boolean awaitsContinuation(String sessionId) {
        return toBeContinued.test(sessionId);
    }

    /** 대상이 끝난 대화에 한 일. */
    public enum End {
        DELETED,
        /** 아직 지우지 않는다 — 턴이 돌거나, 이어 갈 것이나 바깥에서 기다리는 것이 있거나, 주인이 아직 못 본 것이 있다. 나중에 다시 부른다. */
        WAITS,
        /** 다른 사람이 있어 지우지 않는다. */
        SHARED,
        GONE
    }

    /**
     * 대상이 끝난 대화를 화면의 삭제와 같은 길로 지운다. 턴이 남긴 백그라운드 작업은 막지 않는다.
     */
    public End end(String sessionId, String owner) {
        // 대화의 상태보다 먼저 읽는다 — 소식은 턴이 선 뒤에 전한 것이 되므로, 여기서 남은 것이 없으면 그 턴은 아래에서 보인다.
        boolean awaits = waits.anyOpen(sessionId);
        SessionStore.SessionInfo found = sessions.find(sessionId, owner).orElse(null);
        if (found == null) {
            return End.GONE;
        }
        if (store.members(sessionId).stream().filter(SessionStore.Member::isPerson).count() > 1) {
            return End.SHARED;
        }
        if (awaits || !"idle".equals(found.state()) || sessions.turnRunning(sessionId)
                || store.limitStops().stream().anyMatch(s -> s.sessionId().equals(sessionId))) {
            return End.WAITS;
        }
        Long said = store.ownerMustSee(sessionId).orElse(null);
        if (said != null && (found.readAt() == null || said > found.readAt())) {
            return End.WAITS;
        }
        sessions.delete(sessionId, owner);
        return End.DELETED;
    }

    /**
     * 전에 연 대화의 다음 턴을 연다. 제목이 {@code named} 그대로면 {@code title} 로 바꾼다 — 그 밖의 제목은 사람이 정했거나 이미 사건이
     * 준 것이라 두고 간다.
     *
     * @param named 트리거의 이름
     * @param title 사건이 주는 제목. 없으면 null
     * @throws Refused   턴이 서지 못했을 때 — 그 사이 턴이 돌기 시작했으면 {@code session.busy} 다
     * @throws NotOpened 턴이 서기 전에 실패했을 때. 그 밖의 예외는 턴이 섰을 수도 있다
     */
    public Started next(String sessionId, String owner, long triggerId, String named, String title, String text) {
        return next(sessionId, owner, triggerId, named, title, text, session -> {
        });
    }

    /** @param handingOver {@link #start} 의 같은 이름 */
    public Started next(String sessionId, String owner, long triggerId, String named, String title, String text,
                        Consumer<String> handingOver) {
        boolean saying = false;
        try {
            if (title != null) {
                store.replaceTitleIf(sessionId, SessionTitles.chosen(named), title);
            }
            saying = true;
            SessionService.Said said = sessions.startNext(sessionId, owner, text, null, () -> {
                handingOver.accept(sessionId);
                // 더 일찍 걸면 그 사이 주인이 친 말의 턴이 꺼내 간다.
                store.stampNextTurn(sessionId, triggerId);
            });
            if ("joined".equals(said.mode())) {
                // 살핀 직후 오케스트레이터가 스스로 연 턴에 들어갔다 — 표시는 그 턴의 것이 아니라 다음 턴에 남으면 안 된다.
                store.stampNextTurn(sessionId, null);
            }
            return new Started(sessionId, said.workflowId());
        } catch (RuntimeException e) {
            store.stampNextTurn(sessionId, null);
            throw failure(e, saying);
        }
    }

    /**
     * 트리거가 실패했거나 꺼졌다는 시스템의 말을 주인에게 남긴다 — 주인이 켜 둔 기본 채팅이 있으면 거기 남기고 주인을 부른다. 그 말은
     * 실패한 발화의 대화, 없으면 그 트리거가 마지막으로 돈 대화로 이어진다. 기본 채팅이 없으면 {@code sessionId} 가 있고 주인이 볼 수 있으면 거기, 아니면 그
     * 트리거가 마지막으로 돈 대화, 그것도 없으면 트리거의 이름으로 하나 연다.
     *
     * @param sessionId 실패한 발화의 대화. 없으면 null
     * @param code      {@link Entry.SystemMessage#TRIGGER_FAILED} · {@link Entry.SystemMessage#TRIGGER_OFF}
     * @throws Refused 남길 대화를 열 수 없을 때
     */
    public void tell(String owner, String ownerName, Long universeId, long triggerId, String title,
                     String orchestrator, String sessionId, String code, String reason) {
        Optional<String> ran = sessionId != null && reach(sessionId, owner) != Reach.GONE ? Optional.of(sessionId)
                : store.sessionOfTrigger(owner, triggerId).filter(s -> reach(s, owner) != Reach.GONE);
        String id = SystemWords.newId();
        String chat = words.defaultChatOf(owner).orElse(null);
        if (chat != null) {
            words.sayInDefaultChat(chat, owner, new Entry.SystemMessage(id, code, title, reason,
                    ran.filter(s -> !s.equals(chat)).orElse(null)));
            return;
        }
        store.recordTriggerMessage(ran.orElseGet(() -> openToTell(owner, ownerName, universeId, orchestrator, title)),
                owner, triggerId, new Entry.SystemMessage(id, code, title, reason));
    }

    private String openToTell(String owner, String ownerName, Long universeId, String orchestrator, String title) {
        String opened;
        try {
            // 트리거의 Universe 에 더는 닿지 않는 것이 실패의 까닭일 수 있다 — 그 말은 주인의 기본 Universe 에 남긴다.
            boolean reachable = universeId == null || sessions.universesOf(owner).contains(universeId);
            opened = openOnWhatStands(owner, ownerName, reachable ? universeId : null, orchestrator);
        } catch (SessionService.Rejected e) {
            throw new Refused(e.code(), e.getMessage());
        }
        sessions.rename(opened, owner, title);
        return opened;
    }

    // 트리거의 오케스트레이터가 서지 못하는 것이 실패의 까닭일 수 있다 — 시스템의 말만 담을 대화는 배포의 기본으로라도 연다.
    private String openOnWhatStands(String owner, String ownerName, Long universeId, String orchestrator) {
        if (orchestrator != null) {
            try {
                return sessions.createUnattended(owner, ownerName, universeId, orchestrator).id();
            } catch (RuntimeException e) {
                log.warn("[trigger] 트리거의 오케스트레이터 {} 로 알릴 대화를 열지 못해 배포의 기본으로 연다: {}", orchestrator,
                        e.toString());
            }
        }
        return sessions.createUnattended(owner, ownerName, universeId, null).id();
    }

    // 턴이 서지 못한 빈 대화는 주인의 목록에 남기지 않는다.
    private void forget(String sessionId, String owner) {
        try {
            sessions.delete(sessionId, owner);
        } catch (RuntimeException e) {
            log.warn("[trigger] 턴이 서지 못한 대화를 거두지 못했다: sessionId={}: {}", sessionId, e.toString());
        }
    }
}
