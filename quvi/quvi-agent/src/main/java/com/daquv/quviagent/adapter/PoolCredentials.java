package com.daquv.quviagent.adapter;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * {@code pool} — 한 오케스트레이터의 계정 여럿(계정마다 그 오케스트레이터의 설정 디렉토리). 풀은 오케스트레이터마다 따로여서 다른
 * 오케스트레이터에게 빌려 주지 않는다 — 임대의 꼴과 대화 기록을 옮겨 적는 방법만 구현이 정한다.
 *
 * <p> 대화는 처음 받은 계정에 고정되고(세션 기록이 그 디렉토리에 있다) 한도·인증·정지로 더
 * 못 쓰게 된 계정에서만 다른 계정으로 옮겨 간다 — 그때 기록을 새 디렉토리로 옮겨 적어 이어 열린다. 한도가 난 계정은
 * {@code limitHold} 동안 배정에서 빠진다.
 *
 * <p>고름은 배정할 수 있는 계정을 돌아가며다. 전부 한도면 가장 먼저 풀리는 계정으로 그냥 준다 — 실패 양상이 종전과 같고 호출부의
 * 안내가 그대로 선다. 로그인이 안 됐거나 정지된 계정은 한도와 상관없이 배정되지 않는다. 계정 목록과 한도 표시는 {@link Book} 이
 * 쥔다 — 배포의 풀은 DB 에 있어 인스턴스들이 같이 보고 재시작을 넘는다.
 */
public abstract class PoolCredentials implements CredentialSource {

    /** 대화 → 계정 이름. 재시작을 넘어 남아야 같은 대화가 같은 디렉토리에서 이어 열린다. */
    public interface Pins {
        Optional<String> find(String sessionId);

        void pin(String sessionId, String account);

        void unpin(String sessionId);
    }

    /** 풀의 계정들과 한도 표시를 쥔 곳. {@link #accounts} 는 부를 때마다 지금의 모습이다. */
    public interface Book {
        List<Entry> accounts();

        void hold(String name, Instant until);

        default void observe(String name, UsageWindows windows) {
        }
    }

    /**
     * 풀의 계정 하나의 지금 모습. {@code token} 은 로그에 싣지 않는다. {@code signedIn} 이 아니면 쓸 자격이 없고,
     * {@code limitedUntil} 이 미래면 그때까지 한도다. {@code sevenDayUtil}(%)·{@code sevenDayReset}·{@code fiveHourUtil}(%)은 계정의
     * 사용률을 읽은 값 — 모르거나 요금제에 없는 창은 null.
     */
    public record Entry(String name, Path dir, String token, boolean signedIn, boolean paused, Instant limitedUntil,
                        Integer sevenDayUtil, Instant sevenDayReset, Integer fiveHourUtil) {

        public Entry(String name, Path dir, String token, boolean signedIn, boolean paused, Instant limitedUntil) {
            this(name, dir, token, signedIn, paused, limitedUntil, null, null);
        }

        public Entry(String name, Path dir, String token, boolean signedIn, boolean paused, Instant limitedUntil,
                     Integer sevenDayUtil, Instant sevenDayReset) {
            this(name, dir, token, signedIn, paused, limitedUntil, sevenDayUtil, sevenDayReset, null);
        }

        /** 사용률을 한 창이라도 읽은 계정인가. */
        public boolean usageKnown() {
            return sevenDayUtil != null || fiveHourUtil != null;
        }

        int sevenDayUsed() {
            return sevenDayUtil == null ? 0 : sevenDayUtil;
        }

        int fiveHourUsed() {
            return fiveHourUtil == null ? 0 : fiveHourUtil;
        }

        public Entry {
            if (name == null || name.isBlank() || dir == null) {
                throw new IllegalArgumentException("계정은 이름과 디렉토리가 필요하다");
            }
        }

        public boolean limitedAt(Instant now) {
            return limitedUntil != null && limitedUntil.isAfter(now);
        }

        public boolean assignableAt(Instant now) {
            return signedIn && !paused && !limitedAt(now);
        }

        @Override
        public String toString() {
            return "Entry[name=" + name + "]";
        }
    }

    /** 풀의 계정 하나 — 이름은 고정의 키라 풀 안에서 겹치지 않는다. 설정으로 정한 고정된 풀의 항목이다. */
    public record Account(String name, Path dir) {

        public Account {
            if (name == null || name.isBlank() || dir == null) {
                throw new IllegalArgumentException("계정은 이름과 디렉토리가 필요하다");
            }
        }
    }

    /** 새 대화를 받지 않는 7일 사용률(%) — 이 선 밑의 계정이 있는 동안 넘은 계정은 새 대화를 받지 않는다. */
    public static final int NEARLY_FULL = 98;

    private final Book book;
    private final Pins pins;
    private final Clock clock;
    private final Duration limitHold;
    // 임대는 어느 대화의 것인지 싣지 않는다 — 돌려받을 때 그 대화의 고정을 풀려고 이 객체가 건넨 것을 기억한다.
    private final Map<Lease, String> held = new IdentityHashMap<>();
    private int cursor;

    protected PoolCredentials(Book book, Pins pins, Clock clock, Duration limitHold) {
        this.book = book;
        this.pins = pins;
        this.clock = clock;
        this.limitHold = limitHold;
    }

    /** 설정으로 정한 계정들 — 한도 표시는 이 프로세스의 메모리뿐이다. 모두 로그인되어 있다고 본다. */
    protected static Book fixed(List<Account> accounts) {
        if (accounts == null || accounts.isEmpty()) {
            throw new IllegalArgumentException("풀에는 계정이 하나 이상 있어야 한다");
        }
        if (accounts.stream().map(Account::name).distinct().count() != accounts.size()) {
            throw new IllegalArgumentException("풀의 계정 이름이 겹친다");
        }
        List<Account> list = List.copyOf(accounts);
        Map<String, Instant> outUntil = new HashMap<>();
        return new Book() {
            @Override
            public synchronized List<Entry> accounts() {
                List<Entry> entries = new ArrayList<>();
                for (Account a : list) {
                    entries.add(new Entry(a.name(), a.dir(), null, true, false, outUntil.get(a.name())));
                }
                return entries;
            }

            @Override
            public synchronized void hold(String name, Instant until) {
                outUntil.put(name, until);
            }
        };
    }

    @Override
    public boolean standing() {
        return book.accounts().stream().anyMatch(a -> a.signedIn() && !a.paused());
    }

    @Override
    public Lease acquire(String owner, String sessionId) {
        return acquire(owner, sessionId, null);
    }

    @Override
    public synchronized Lease acquire(String owner, String sessionId, String recordId) {
        List<Entry> all = book.accounts();
        Instant now = clock.instant();
        Entry pinned = pins.find(sessionId).flatMap(name -> byName(all, name)).orElse(null);
        Entry account;
        if (pinned != null && pinned.assignableAt(now)) {
            account = pinned;
        } else {
            // 고정된 계정은 배정할 수 없는 쪽으로 옮길 곳이 있을 때만 떠난다 — 한도끼리 옮겨 다니는 것은 이득이 없다.
            Entry next = pick(all, now, pinned, pinned == null);
            if (pinned != null && next == null) {
                account = pinned;
            } else if (next == null) {
                throw new IllegalStateException("배정할 수 있는 Claude 계정이 없다 — 계정이 로그인되어 있고 정지되지 않았는지 본다");
            } else {
                if (pinned != null) {
                    copyRecord(pinned.dir(), next.dir(), recordId);
                }
                pins.pin(sessionId, next.name());
                account = next;
            }
        }
        Lease lease = lease(account);
        held.put(lease, sessionId);
        return lease;
    }

    /**
     * 거절 문구가 말한 리셋까지 뺀다. 리셋을 모른 채 잡은 {@code limitHold} 는 이 시각이 이르든 늦든 바꾸고, 그보다 먼 보류(읽은 창이
     * 잡은 것)는 줄이지 않는다.
     */
    @Override
    public synchronized void heldUntil(String account, Instant resetAt) {
        Instant now = clock.instant();
        if (!resetAt.isAfter(now)) {
            return;
        }
        byName(book.accounts(), account).ifPresent(a -> {
            Instant held = a.limitedUntil();
            if (held == null || !held.isAfter(resetAt) || !held.isAfter(now.plus(limitHold))) {
                book.hold(account, resetAt);
            }
        });
    }

    @Override
    public synchronized void release(Lease lease, LeaseOutcome outcome) {
        held.remove(lease);
        Path leased = leaseDir(lease);
        if (outcome != LeaseOutcome.LIMITED || leased == null) {
            return;
        }
        // 고정은 풀지 않는다 — 한도 난 계정은 배정에서 빠져 있어, 대화의 다음 임대가 다른 계정으로 옮기며 기록을 따라 옮긴다.
        for (Entry account : book.accounts()) {
            // 리셋 시각으로 이미 빠진 계정은 그대로 둔다 — 정해 둔 시간은 리셋을 모를 때의 것이다.
            if (account.dir().equals(leased) && !account.limitedAt(clock.instant())) {
                book.hold(account.name(), clock.instant().plus(limitHold));
            }
        }
    }

    @Override
    public void observe(Lease lease, UsageWindows windows) {
        Path leased = leaseDir(lease);
        if (leased == null) {
            return;
        }
        book.accounts().stream().filter(a -> a.dir().equals(leased)).forEach(a -> book.observe(a.name(), windows));
    }

    /**
     * 한도로 멈춘 대화를 다른 계정에서 이어 갈 수 있는가 — 멈춘 계정은 배정에서 빠져 있고 그 밖의 계정 하나가 배정될 수 있을 때. 멈춘
     * 계정이 아직 배정될 수 있으면(한도가 풀렸다) 같은 계정을 다시 부르는 것이라 기다린다.
     */
    @Override
    public boolean canContinue(String stoppedAccount) {
        Instant now = clock.instant();
        List<Entry> all = book.accounts();
        boolean stoppedStillOpen = stoppedAccount != null
                && all.stream().anyMatch(a -> a.name().equals(stoppedAccount) && a.assignableAt(now));
        return !stoppedStillOpen && all.stream().anyMatch(a -> !a.name().equals(stoppedAccount) && a.assignableAt(now));
    }

    @Override
    public boolean canRun(String account) {
        Instant now = clock.instant();
        return byName(book.accounts(), account).filter(a -> a.assignableAt(now)).isPresent();
    }

    /**
     * 사용률을 알고 7일 사용률이 {@code below}% 밑이며 지금 배정할 수 있는 계정 가운데 7일 창이 가장 먼저 끝나는 것(같으면 5시간 사용률,
     * 그다음 7일 사용률이 낮은 것). 없으면 null.
     * 새 대화에 줄 계정과 대화를 옮겨 갈 계정이 같은 고름을 쓴다.
     */
    public static Entry lowest(List<Entry> accounts, Instant now, int below) {
        return accounts.stream().filter(a -> a.assignableAt(now) && a.usageKnown() && a.sevenDayUsed() < below)
                .min(Comparator.comparing((Entry a) -> a.sevenDayReset(), Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparingInt(Entry::fiveHourUsed).thenComparingInt(Entry::sevenDayUsed)).orElse(null);
    }

    /** 이 계정이 건네는 임대. */
    protected abstract Lease lease(Entry account);

    /** 임대가 가리키는 계정의 디렉토리. 이 풀의 임대가 아니면 null. */
    protected abstract Path leaseDir(Lease lease);

    /**
     * 대화의 기록을 한 디렉토리에서 다른 디렉토리로 옮겨 적는다. 옮기지 못하면 {@code to} 에 있던 그 대화의 옛 기록도 지운다 — 이어 여는 쪽이
     * 기록이 없다고 알아 새로 시작한다. 기록 이름이 없으면 아무것도 하지 않는다.
     */
    protected abstract void copyRecord(Path from, Path to, String recordId);

    private static Optional<Entry> byName(List<Entry> all, String name) {
        return all.stream().filter(a -> a.name().equals(name)).findFirst();
    }

    /**
     * 배정할 계정. 배정할 수 있는 것을 돌아가며 주고, 하나도 없으면 — {@code soonestIfNone} 일 때 — 로그인되어 있고 정지되지 않은 것
     * 가운데 한도가 가장 먼저 풀리는 것을 준다. 그것도 없으면 null.
     *
     * @param except 고르지 않을 계정(대화가 떠나려는 계정). null 이면 가리지 않는다
     */
    private Entry pick(List<Entry> all, Instant now, Entry except, boolean soonestIfNone) {
        List<Entry> candidates = all.stream().filter(a -> except == null || !a.name().equals(except.name())).toList();
        List<Entry> assignable = candidates.stream().filter(a -> a.assignableAt(now)).toList();
        if (!assignable.isEmpty()) {
            // 7일 사용률을 아는 계정 가운데 한계선(98%) 밑에서 7일 창이 가장 먼저 끝나는 것부터 쓴다 — 창이 끝나면 버려질 몫을 먼저 쓴다.
            // 모르는 계정은 그 뒤에 돌아가며, 한계선을 넘은 계정은 다른 곳이 없을 때만.
            Entry low = lowest(assignable, now, NEARLY_FULL);
            if (low != null) {
                return low;
            }
            List<Entry> unknown = assignable.stream().filter(a -> !a.usageKnown()).toList();
            if (!unknown.isEmpty()) {
                return unknown.get(Math.floorMod(cursor++, unknown.size()));
            }
            return assignable.stream().min(Comparator.comparingInt(Entry::sevenDayUsed)).orElseThrow();
        }
        if (!soonestIfNone) {
            return null;
        }
        Entry soonest = null;
        for (Entry account : candidates) {
            if (account.signedIn() && !account.paused()
                    && (soonest == null || account.limitedUntil().isBefore(soonest.limitedUntil()))) {
                soonest = account;
            }
        }
        return soonest;
    }
}
