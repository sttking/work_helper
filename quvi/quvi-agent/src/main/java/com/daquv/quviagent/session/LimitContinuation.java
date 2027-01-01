package com.daquv.quviagent.session;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import com.daquv.quviagent.coordination.Sweeper;
import com.daquv.quviagent.credential.OrchestratorCredentials;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.words.Words;

import lombok.extern.slf4j.Slf4j;

/**
 * 계정의 한도로 턴이 끝난 대화를 1분 뒤 다른 계정에서 이어 간다(AGH-I21a) — 앱이 정한 말을 소유자의 말로 보낸다. 사람이 그 뒤에 말했거나
 * 턴이 돌거나 질문이 답을 기다리거나 대화가 지워졌으면 보내지 않는다. 멈춘 계정 말고 배정될 계정이 없으면 기다리며 매 주기 다시 보고,
 * 백그라운드 작업이 돌거나 보낸 것이 거절되면 5분 뒤에 다시 본다. 횟수의 제한은 없고 한 멈춤은 한 번만 이어 간다. 7일 지난 멈춤은
 * 놓는다. 정리를 도는 인스턴스 하나만 이 일을 한다.
 */
@Slf4j
final class LimitContinuation implements Sweeper {

    static final Duration AFTER = Duration.ofMinutes(1);
    static final Duration RETRY = Duration.ofMinutes(5);
    static final Duration GIVE_UP = Duration.ofDays(7);

    private final SessionStore store;
    private final SessionService sessions;
    private final OrchestratorCredentials credentials;
    private final Supplier<String> language;
    private final BooleanSupplier opensTurns;
    private final Clock clock;
    private final Map<String, Instant> nextTry = new ConcurrentHashMap<>();

    LimitContinuation(SessionStore store, SessionService sessions, OrchestratorCredentials credentials,
                      Supplier<String> language, BooleanSupplier opensTurns, Clock clock) {
        this.store = store;
        this.sessions = sessions;
        this.credentials = credentials;
        this.language = language;
        this.opensTurns = opensTurns;
        this.clock = clock;
    }

    @Override
    public String name() {
        return "limit-continuation";
    }

    @Override
    public int sweep() {
        Instant now = clock.instant();
        int handled = 0;
        for (SessionStore.LimitStop stop : store.limitStops()) {
            if (now.isAfter(stop.at().plus(GIVE_UP))) {
                if (store.clearLimitStop(stop.sessionId())) {
                    handled++;
                }
                nextTry.remove(stop.sessionId());
                continue;
            }
            if (now.isBefore(stop.at().plus(AFTER)) || now.isBefore(nextTry.getOrDefault(stop.sessionId(), Instant.MIN))
                    || sessions.turnRunning(stop.sessionId()) || sessions.questionWaits(stop.sessionId())) {
                continue;
            }
            String adapter = store.orchestratorOf(stop.sessionId()).orElse("");
            // 이미 다른 계정으로 옮겨진 대화는 멈춘 계정이 다시 배정될 수 있게 되었어도 그 계정에서 돌지 않는다.
            String account = store.credentialAccount(stop.sessionId()).orElse(null);
            boolean moved = account != null && stop.account() != null && !account.equals(stop.account());
            if (!(moved && credentials.canRun(SessionCapabilities.wireAdapter(adapter), account))
                    && !credentials.canContinue(SessionCapabilities.wireAdapter(adapter), stop.account())) {
                continue;
            }
            // 보내면 계정을 옮기려고 열린 세션을 닫아, 거기서 도는 백그라운드 작업이 함께 끝난다.
            if (sessions.backgroundWorkRuns(stop.sessionId())) {
                nextTry.put(stop.sessionId(), now.plus(RETRY));
                continue;
            }
            // 도는 사이 자리가 옮겨졌으면 남은 것은 자리를 쥔 인스턴스가 잇는다.
            if (!opensTurns.getAsBoolean()) {
                break;
            }
            try {
                boolean sent = sessions.continueAfterLimit(stop, words());
                nextTry.remove(stop.sessionId());
                if (!sent) {
                    continue;
                }
                handled++;
                log.info("[limit-continuation] continued session {} on another account", stop.sessionId());
            } catch (SessionService.Rejected e) {
                nextTry.put(stop.sessionId(), now.plus(RETRY));
                log.info("[limit-continuation] not sent for session {} yet: {}", stop.sessionId(), e.code());
            } catch (RuntimeException e) {
                nextTry.put(stop.sessionId(), now.plus(RETRY));
                log.warn("[limit-continuation] failed for session {}: {}", stop.sessionId(), e.toString());
            }
        }
        return handled;
    }

    private String words() {
        return Words.in(language.get(), "continue.limit");
    }

    /** 이어 가려고 앱이 넣은 말인가 — 사람의 말로 서지만 사람이 친 것이 아니다. */
    static boolean isWords(String text) {
        return Words.every("continue.limit").contains(text.strip());
    }
}
