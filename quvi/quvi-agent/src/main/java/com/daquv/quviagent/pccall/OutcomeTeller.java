package com.daquv.quviagent.pccall;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.daquv.quviagent.store.SessionOwners;
import com.daquv.quviagent.words.PersonLanguage;
import com.daquv.quviagent.words.Words;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;

/**
 * 호출의 결과를 대화에 알린다(RD-I12) — 알렸다는 표시가 커밋된 뒤에, 그 트랜잭션과 상관없는 스레드에서. 알리지 못하면 표시를 걷어 다음 정리가 다시
 * 알리게 하고, {@link #TRIES} 번 실패하면 놓는다.
 */
@Slf4j
@Component
class OutcomeTeller {

    // 턴이 선 뒤에 난 실패도 실패로 온다 — 끝없이 되풀이하면 그때마다 턴이 열린다.
    static final int TRIES = 5;
    // 턴을 여는 일은 샌드박스를 기다릴 수 있다 — 한 대화가 다른 대화의 알림을 막지 않게 여럿이다.
    private static final int THREADS = 4;

    private final QuringPcCallRepository calls;
    private final SessionOwners owners;
    // 알림은 대화의 턴을 연다 — 대화 면이 호출의 대기열을 쓰므로 서로 물리지 않게 알릴 때 찾는다.
    private final Supplier<AppNotices> notices;
    private final Executor executor;
    private final UnaryOperator<String> languageOf;
    private final Set<String> notBegun = ConcurrentHashMap.newKeySet();
    private final Map<String, Integer> failures = new HashMap<>();

    @Autowired
    OutcomeTeller(QuringPcCallRepository calls, SessionOwners owners, ObjectProvider<AppNotices> notices,
                  PersonLanguage languages) {
        this(calls, owners, () -> notices.getIfAvailable(() -> AppNotices.NONE), Executors.newFixedThreadPool(THREADS, r -> {
            Thread t = new Thread(r, "pc-call-outcome");
            t.setDaemon(true);
            return t;
        }), languages::of);
    }

    OutcomeTeller(QuringPcCallRepository calls, SessionOwners owners, Supplier<AppNotices> notices, Executor executor) {
        this(calls, owners, notices, executor, person -> null);
    }

    OutcomeTeller(QuringPcCallRepository calls, SessionOwners owners, Supplier<AppNotices> notices, Executor executor,
                  UnaryOperator<String> languageOf) {
        this.languageOf = languageOf;
        this.calls = calls;
        this.owners = owners;
        this.notices = notices;
        this.executor = executor;
    }

    /** 도는 트랜잭션이 있으면 커밋된 뒤에, 없으면 곧바로 알린다. */
    void tellAfterCommit(QuringPcCall c, Supplier<String> text) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            hand(c, text);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                // 여기서 바로 턴을 열면 안 된다: 끝난 트랜잭션이 아직 이 스레드에 묶여 있어 안쪽의 쓰기가 거기 합류하고 커밋되지 않는다 — 갱신
                // 문장은 실패하고, 턴의 토큰은 릴레이가 읽지 못한다.
                hand(c, text);
            }
        });
    }

    private void hand(QuringPcCall c, Supplier<String> said) {
        String text;
        try (Words.Scope spoken = Words.speak(() -> languageOf.apply(c.getUserId()))) {
            text = said.get();
        }
        notBegun.add(c.getCallId());
        executor.execute(() -> {
            if (notBegun.remove(c.getCallId())) {
                tell(c, text);
            }
        });
    }

    // 대화가 더는 돌 수 없거나 그 사람의 것이 아니면 알리지 않는다.
    private void tell(QuringPcCall c, String text) {
        String id = c.getCallId();
        try {
            Optional<SessionOwners.Standing> standing = owners.of(c.getSessionId());
            if (standing.isPresent() && standing.get().state() == SessionOwners.State.ACTIVE
                    && c.getUserId().equals(standing.get().ownerId())) {
                notices.get().tell(c.getSessionId(), c.getUserId(), text);
            }
            forget(id);
        } catch (RuntimeException e) {
            if (failed(id) < TRIES) {
                log.warn("[pc-call] outcome not told to the conversation yet id={}", id, e);
                untell(id);
            } else {
                log.error("[pc-call] outcome not told to the conversation, given up after {} tries id={}", TRIES, id, e);
                forget(id);
            }
        }
    }

    private int failed(String id) {
        synchronized (failures) {
            return failures.merge(id, 1, Integer::sum);
        }
    }

    private void forget(String id) {
        synchronized (failures) {
            failures.remove(id);
        }
    }

    private void untell(String id) {
        try {
            calls.untell(id);
        } catch (RuntimeException e) {
            log.error("[pc-call] outcome lost to the conversation, its mark could not be taken back id={}", id, e);
        }
    }

    /** 시작하지 못한 알림은 다음에 뜬 프로세스나 다른 인스턴스가 알린다. */
    @PreDestroy
    void stop() {
        if (executor instanceof ExecutorService pool) {
            pool.shutdown();
        }
        for (String id : notBegun) {
            if (notBegun.remove(id)) {
                untell(id);
            }
        }
    }
}
