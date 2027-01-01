package com.daquv.quviagent.credential;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.UnaryOperator;

import com.daquv.quviagent.adapter.PoolCredentials;
import com.daquv.quviagent.coordination.LeaseService;
import com.daquv.quviagent.words.Words;

/**
 * 가득 찬 계정에서 대화를 옮겼거나 옮길 곳이 없다는 것을 System Admin 에게 말한다 — 계정과 단계(98·99·100%)마다 한 번이고, 더 높은 단계는
 * 다시 말한다. 계정이 98% 밑으로 내려가면 다음에 찰 때 처음부터 다시 말한다.
 *
 * <p>함정: 읽기와 옮기기는 인스턴스마다 돈다. 말했다는 표시는 {@link Told} 로 인스턴스들이 나눠 쓰고, 이 객체의 기억은 그 표시를 언제 지울지
 * 정하는 데에만 쓴다 — 주기마다 지우면 다른 인스턴스가 방금 남긴 표시까지 지워 같은 말이 되풀이된다.
 */
public final class FullAccountNotices {

    /** 말했다는 표시 — 모든 인스턴스가 같은 것을 본다. */
    public interface Told {

        /** 처음이면 표시하고 true. 표시는 {@code keep} 뒤에 스스로 사라진다. */
        boolean first(String key, Duration keep);

        void clear(String key);

        /** DB 의 lease 로 나눠 쓰는 표시 — 배포가 프로세스를 바꿔도 남는다. */
        static Told sharedBy(LeaseService leases) {
            return new Told() {
                @Override
                public boolean first(String key, Duration keep) {
                    return leases.tryAcquire(key, keep.toSeconds());
                }

                @Override
                public void clear(String key) {
                    leases.clear(key);
                }
            };
        }

        /** 인스턴스가 하나인 배포의 표시 — 이 프로세스의 메모리에 둔다. */
        static Told inMemory(Clock clock) {
            Map<String, Instant> until = new ConcurrentHashMap<>();
            return new Told() {
                @Override
                public boolean first(String key, Duration keep) {
                    Instant now = clock.instant();
                    until.values().removeIf(end -> !end.isAfter(now));
                    return until.putIfAbsent(key, now.plus(keep)) == null;
                }

                @Override
                public void clear(String key) {
                    until.remove(key);
                }
            };
        }
    }

    /** System Admin 모두에게 말하는 길. */
    public interface Admins {

        /** @param words 받는 사람의 언어({@code ko}·{@code en})를 받아 그 언어의 글을 낸다 */
        void tell(UnaryOperator<String> words);
    }

    static final FullAccountNotices NONE = new FullAccountNotices(new Told() {
        @Override
        public boolean first(String key, Duration keep) {
            return false;
        }

        @Override
        public void clear(String key) {
        }
    }, words -> {
    }, Clock.systemUTC());

    private static final List<Integer> STEPS = List.of(98, 99, 100);
    private static final String MOVED = "moved";
    private static final String NOWHERE = "nowhere";
    // 창이 끝난 뒤에도 잠깐은 끝난 창의 값이 읽힐 수 있다.
    private static final Duration AFTER_RESET = Duration.ofHours(1);
    private static final Duration WINDOW = Duration.ofDays(7);

    private final Told told;
    private final Admins admins;
    private final Clock clock;
    private final Set<String> roomSeen = ConcurrentHashMap.newKeySet();
    private final Set<String> nowhereSeen = ConcurrentHashMap.newKeySet();

    public FullAccountNotices(Told told, Admins admins, Clock clock) {
        this.told = told;
        this.admins = admins;
        this.clock = clock;
    }

    /** @param windowEnds 이 계정의 7일 창이 끝나는 때. 모르면 null */
    void tell(String account, int percent, Instant windowEnds, OrchestratorAccounts.MovedOff done) {
        roomSeen.remove(account);
        Instant now = clock.instant();
        Duration keep = (windowEnds == null || !windowEnds.isAfter(now) ? WINDOW : Duration.between(now, windowEnds))
                .plus(AFTER_RESET);
        if (done.to() == null) {
            nowhereSeen.add(account);
            if (first(NOWHERE, account, percent, keep)) {
                admins.tell(language -> nowhere(language, account, percent, done.unread()));
            }
            return;
        }
        if (nowhereSeen.remove(account)) {
            clear(NOWHERE, account);
        }
        if (done.moved() > 0 && first(MOVED, account, percent, keep)) {
            admins.tell(language -> moved(language, account, percent, done));
        }
    }

    /** 이 계정이 98% 밑으로 읽혔다. */
    void roomAgain(String account) {
        // 이 프로세스가 처음 볼 때도 지운다 — 표시를 남긴 프로세스가 사라졌을 수 있다.
        if (roomSeen.add(account)) {
            nowhereSeen.remove(account);
            clear(MOVED, account);
            clear(NOWHERE, account);
        }
    }

    // 지난 단계도 함께 표시한다 — 값이 98% 위에서 오르내려도 낮은 단계를 뒤늦게 말하지 않는다.
    private boolean first(String what, String account, int percent, Duration keep) {
        boolean first = false;
        for (int step : STEPS) {
            if (step <= percent) {
                first = told.first(key(what, account, step), keep);
            }
        }
        return first;
    }

    private void clear(String what, String account) {
        STEPS.forEach(step -> told.clear(key(what, account, step)));
    }

    private static String key(String what, String account, int step) {
        return "full-account." + what + "." + step + "." + account;
    }

    private static String moved(String language, String from, int percent, OrchestratorAccounts.MovedOff done) {
        return Words.in(language, "account.moved", "from", from, "percent", percent, "count", done.moved(), "to", done.to())
                + (done.stopped() > 0 ? Words.in(language, "account.moved.stopped", "count", done.stopped()) : "")
                + (done.left() > 0 ? Words.in(language, "account.moved.left", "count", done.left()) : "");
    }

    private static String nowhere(String language, String from, int percent, List<String> unread) {
        return Words.in(language, "account.nowhere", "from", from, "percent", percent, "below", PoolCredentials.NEARLY_FULL)
                + (unread.isEmpty() ? "" : Words.in(language, "account.nowhere.unread", "accounts", String.join(", ", unread)));
    }
}
