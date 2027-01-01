package com.daquv.quviagent.session;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import com.daquv.quviagent.coordination.Sweeper;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.store.SessionStore.CutOffTurn;
import com.daquv.quviagent.words.Words;

import lombok.extern.slf4j.Slf4j;

/**
 * 서버가 다시 떠 끊긴 턴을 그 턴을 일으킨 사람의 턴으로 이어 간다(AGH-I21b) — 앱이 정한 말을 그 대화에 보낸다. 끊긴 뒤 턴이 섰거나 그
 * 사람이 말했으면 보내지 않고, 사람이 멈춘 턴은 되살리지 않는다. 거절되면 다음 주기에 다시 보고 {@link #GIVE_UP} 이 지나면 놓는다.
 *
 * <p>불변식: 이어 갔다는 표시를 따로 두지 않는다 — 이어 선 턴이 끊긴 턴 뒤에 서는 것이 그 표시다.
 */
@Slf4j
final class RestartContinuation implements Sweeper {

    static final Duration GIVE_UP = Duration.ofMinutes(30);
    /** 이어 연 턴이 이만큼 연달아 다시 끊기면 그만둔다 — 그 턴이 서버를 죽이는 것일 수 있다. */
    static final int IN_A_ROW = 5;
    /** 한 주기에 여는 턴 — 다시 뜬 서버에 끊긴 턴이 한꺼번에 몰리지 않게. */
    static final int PER_SWEEP = 5;

    private final SessionStore store;
    private final SessionService sessions;
    private final Supplier<String> language;
    private final SubSessionReports.Exclusive exclusive;
    private final BooleanSupplier opensTurns;
    private final boolean enabled;
    private final Clock clock;

    RestartContinuation(SessionStore store, SessionService sessions, Supplier<String> language,
                        SubSessionReports.Exclusive exclusive, BooleanSupplier opensTurns, boolean enabled,
                        Clock clock) {
        this.store = store;
        this.sessions = sessions;
        this.language = language;
        this.exclusive = exclusive;
        this.opensTurns = opensTurns;
        this.enabled = enabled;
        this.clock = clock;
    }

    @Override
    public String name() {
        return "restart-continuation";
    }

    // 끊긴 턴의 기록과 확인의 취소가 먼저다. 턴을 여는 일은 오래 걸릴 수 있어 다른 정리를 막지 않게 맨 뒤에 선다.
    @Override
    public int order() {
        return 100;
    }

    /** 그 대화의 끊긴 턴을 곧 이어 가는가. */
    boolean awaits(String sessionId) {
        return enabled && store.cutOffTurn(sessionId, since(), IN_A_ROW).isPresent();
    }

    @Override
    public int sweep() {
        if (!enabled) {
            return 0;
        }
        int continued = 0;
        for (CutOffTurn cut : store.cutOffTurns(since(), IN_A_ROW)) {
            // 도는 사이 자리가 옮겨졌으면 남은 것은 자리를 쥔 인스턴스가 잇는다.
            if (continued == PER_SWEEP || !opensTurns.getAsBoolean()) {
                break;
            }
            try {
                // Lease 가 만료해 다른 인스턴스가 같은 목록을 돌아도 한 번만 연다.
                boolean[] sent = new boolean[1];
                exclusive.run("restart-continuation:" + cut.sessionId(), () -> sent[0] = continueIfStillCutOff(cut));
                if (sent[0]) {
                    continued++;
                }
            } catch (SessionService.Rejected e) {
                log.info("[restart-continuation] not sent for session {} yet: {}", cut.sessionId(), e.code());
            } catch (RuntimeException e) {
                log.warn("[restart-continuation] failed for session {}: {}", cut.sessionId(), e.toString());
            }
        }
        return continued;
    }

    private boolean continueIfStillCutOff(CutOffTurn cut) {
        if (store.cutOffTurn(cut.sessionId(), since(), IN_A_ROW).filter(cut::equals).isEmpty()) {
            return false;
        }
        sessions.continueAfterRestart(cut, words(cut.person()));
        log.info("[restart-continuation] continued session {} after workflow {}", cut.sessionId(), cut.workflowId());
        return true;
    }

    private Instant since() {
        return clock.instant().minus(GIVE_UP);
    }

    private String words(String person) {
        String chosen = sessions.languageOf(person);
        return Words.in(chosen == null || chosen.isBlank() ? language.get() : chosen, "continue.restart");
    }
}
