package com.daquv.quviagent.session;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import com.daquv.quviagent.push.PhoneStore;
import com.daquv.quviagent.push.Phones;
import com.daquv.quviagent.store.PersonCallStore;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.store.SessionStore.SessionInfo;
import com.daquv.quviagent.store.SessionStore.ToCheck;
import com.daquv.quviagent.store.SubSessionStore.Link;

import lombok.extern.slf4j.Slf4j;

/**
 * 휴대폰을 등록한 사람에게 온 것을 휴대폰에 알린다. 무엇이 알릴 것인지는 화면의 알림(web 의 {@code useSessions}·{@code useToCheck})과
 * 같다: 답·승인을 기다리는 것, 읽지 않은 데서 처음 온 메시지와 태그, 읽지 않은 끝난 답.
 *
 * <p>invariant: 같은 일은 인스턴스가 몇이든 한 번 알린다({@link PhoneStore#claim}). 어느 기기에서든 사람이 앞에 두고 있는 대화는 알리지
 * 않는다 — 앞에 둔 화면이 읽음 표시를 올리므로, {@code grace} 만큼 기다렸다가 본다. 울리지 않는 시간에 온 것은 그 시간이 끝나도 알리지
 * 않는다(방에서 사람이 한 말은 알린다).
 *
 * <p>함정: 까닭의 규칙은 화면과 여기 두 곳에 있다 — 한쪽을 바꾸면 다른 쪽도 바꾼다.
 */
@Slf4j
final class PhoneWatch {

    /** 이보다 오래된 일은 새 소식이 아니다 — 서버가 다시 뜰 때 묵은 것이 한꺼번에 울리지 않게. */
    static final Duration FRESH = Duration.ofMinutes(10);
    private static final int RECENT = 20;
    private static final Duration PURGE_EVERY = Duration.ofHours(6);

    private final SubSessions subSessions;
    private final SessionService sessions;
    private final SessionStore store;
    private final PersonCallStore calls;
    private final PhoneStore phones;
    private final Phones ringer;
    private final BooleanSupplier serving;
    private final Clock clock;
    private final long refreshMs;
    private final long graceMs;

    private final Map<String, Runnable> watched = new ConcurrentHashMap<>();
    private final Set<String> due = ConcurrentHashMap.newKeySet();
    private ScheduledExecutorService worker;
    private Instant purgedAt = Instant.EPOCH;

    PhoneWatch(SubSessions subSessions, SessionService sessions, SessionStore store, PersonCallStore calls,
               PhoneStore phones, Phones ringer, BooleanSupplier serving, Clock clock, long refreshMs, long graceMs) {
        this.subSessions = subSessions;
        this.sessions = sessions;
        this.store = store;
        this.calls = calls;
        this.phones = phones;
        this.ringer = ringer;
        this.serving = serving;
        this.clock = clock;
        this.refreshMs = refreshMs;
        this.graceMs = graceMs;
    }

    synchronized void start() {
        if (refreshMs <= 0) {
            return;
        }
        worker = Executors.newScheduledThreadPool(2, r -> {
            Thread t = new Thread(r, "phone-watch");
            t.setDaemon(true);
            return t;
        });
        worker.scheduleWithFixedDelay(this::refresh, 0, refreshMs, TimeUnit.MILLISECONDS);
    }

    synchronized void stop() {
        if (worker != null) {
            worker.shutdownNow();
        }
        watched.values().forEach(Runnable::run);
        watched.clear();
    }

    private void refresh() {
        try {
            // 거절하는 동안에는 아무도 지켜보지 않는다 — 다시 서비스하면 모두를 새로 보며 시작한다.
            Set<String> people = serving.getAsBoolean() ? new HashSet<>(phones.people()) : Set.of();
            for (String person : people) {
                if (!watched.containsKey(person)) {
                    watched.put(person, store.watchList(person, signal -> later(person, graceMs)));
                    later(person, 0);
                }
            }
            for (String gone : Set.copyOf(watched.keySet())) {
                if (!people.contains(gone)) {
                    watched.remove(gone).run();
                }
            }
            if (serving.getAsBoolean() && purgedAt.plus(PURGE_EVERY).isBefore(clock.instant())) {
                purgedAt = clock.instant();
                phones.purge();
            }
        } catch (RuntimeException e) {
            log.warn("[push] 휴대폰을 등록한 사람을 읽지 못했다: {}", e.toString());
        }
    }

    // 신호는 목록의 줄이 바뀔 때마다 온다 — 예약한 것이 있으면 그것이 함께 본다.
    private void later(String person, long afterMs) {
        if (!due.add(person)) {
            return;
        }
        try {
            worker.schedule(() -> {
                due.remove(person);
                try {
                    long again = serving.getAsBoolean() ? look(person) : 0;
                    if (again > 0) {
                        later(person, again);
                    }
                } catch (RuntimeException e) {
                    log.warn("[push] 휴대폰에 알릴 것을 보지 못했다: {}", e.toString());
                }
            }, afterMs, TimeUnit.MILLISECONDS);
        } catch (RuntimeException e) {
            // 멈추는 중이다.
            due.remove(person);
        }
    }

    /** @return 아직 기다려야 하는 것이 있으면 다시 볼 때까지의 ms, 없으면 0 */
    long look(String person) {
        long now = clock.millis();
        String defaultChat = subSessions.defaultChatOf(person).orElse(null);
        boolean quiet = calls.quietNow(person).isPresent();
        // 한 대화의 여러 소식은 한 번 울린다.
        Set<String> rung = new HashSet<>();
        long again = 0;
        for (ToCheck row : sessions.toCheck(person, defaultChat)) {
            String id = row.session().id();
            if (row.at() < now - FRESH.toMillis()) {
                continue;
            }
            long wait = row.at() + graceMs - now;
            if (wait > 0) {
                again = Math.max(again, Math.min(wait, graceMs));
                continue;
            }
            boolean waiting = row.why() == ToCheck.Why.WAITING;
            if (waiting && cardRead(person, row)) {
                continue;
            }
            Phones.Kind kind = waiting ? Phones.Kind.WAITING
                    : !quiet || row.session().room() ? Phones.Kind.MESSAGE : null;
            if (waiting) {
                claim(rung, person, row.session(), "waiting " + row.at(), row.at(), quiet ? null : kind);
            } else {
                // 읽음이 앞으로 가기 전에 이어서 온 말은 같은 소식이다.
                String unreadFrom = store.readMark(id, person);
                claim(rung, person, row.session(), "words " + unreadFrom, row.at(), kind);
                if (row.tagged()) {
                    claim(rung, person, row.session(), "tagged " + unreadFrom, row.at(), kind);
                }
            }
        }
        List<SessionInfo> recent = sessions.list(person, null, null, RECENT);
        Map<String, Link> links = defaultChat == null ? Map.of()
                : subSessions.links(recent.stream().map(SessionInfo::id).toList());
        for (SessionInfo s : recent) {
            Long at = s.answeredAt();
            if (at == null || !s.unread() || at.equals(s.saidAt()) || at < now - FRESH.toMillis()
                    || defaultChat != null && (links.containsKey(s.id()) && links.get(s.id()).parentSessionId() != null
                            || at.equals(s.triggerAnsweredAt()))) {
                continue;
            }
            long wait = at + graceMs - now;
            if (wait > 0) {
                again = Math.max(again, Math.min(wait, graceMs));
                continue;
            }
            claim(rung, person, s, "answer " + at, at, quiet ? null : Phones.Kind.ANSWER);
        }
        if (!rung.isEmpty()) {
            ringer.nudge();
        }
        return again;
    }

    // 이미 울린 대화의 일은 맡기만 한다.
    private void claim(Set<String> rung, String person, SessionInfo s, String news, long at, Phones.Kind kind) {
        Phones.Kind rings = rung.contains(s.id()) ? null : kind;
        if (phones.claim(person, s.id(), news, at, rings, pathOf(s)) && rings != null) {
            rung.add(s.id());
        }
    }

    /** 떨어져 있던 휴대폰에 이 일을 지금 알려도 되는가 — 그사이 사람이 보았거나 답했거나, 이제 울리지 않는 시간이면 아니다. */
    boolean stands(PhoneStore.Notice notice) {
        if (notice.kind() == Phones.Kind.TEST) {
            return true;
        }
        String person = notice.person();
        SessionInfo s = sessions.find(notice.path().substring(notice.path().lastIndexOf('/') + 1), person).orElse(null);
        if (s == null || calls.quietNow(person).isPresent() && !(s.room() && notice.kind() == Phones.Kind.MESSAGE)) {
            return false;
        }
        long at = notice.at().toEpochMilli();
        return switch (notice.kind()) {
            case WAITING -> toCheck(person, s.id()).filter(row -> row.why() == ToCheck.Why.WAITING && row.at() == at
                    && !cardRead(person, row)).isPresent();
            case MESSAGE -> toCheck(person, s.id()).isPresent();
            case ANSWER -> s.unread() && s.answeredAt() == at;
            default -> !readSince(s, at);
        };
    }

    private Optional<ToCheck> toCheck(String person, String sessionId) {
        return sessions.toCheck(person, subSessions.defaultChatOf(person).orElse(null)).stream()
                .filter(row -> row.session().id().equals(sessionId)).findFirst();
    }

    // 기본 채팅에 선 카드는 그것이 온 대화에서 보았어도 본 것이다.
    private boolean cardRead(String person, ToCheck row) {
        return readSince(row.session(), row.at()) || row.from() != null
                && sessions.find(row.from(), person).filter(s -> readSince(s, row.at())).isPresent();
    }

    private static boolean readSince(SessionInfo s, long at) {
        return s.readAt() != null && s.readAt() >= at;
    }

    static String pathOf(SessionInfo s) {
        return (s.room() ? "/messages/" : "/session/") + s.id();
    }
}
