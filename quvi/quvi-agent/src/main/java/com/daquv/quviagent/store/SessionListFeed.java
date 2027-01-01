package com.daquv.quviagent.store;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.store.SessionStore.ListSignal;

/**
 * 사람마다 이 인스턴스에 열린 대화 목록 스트림 — 이 인스턴스가 쓴 바뀜은 바로 보내고, 다른 인스턴스가 쓴 바뀜은 {@link #pollOnce} 가
 * 참가자 줄의 {@code marked_at} 에서 찾아 보낸다. 같은 바뀜이 두 번 가는 것은 괜찮고(화면은 목록을 다시 읽을 뿐이다) 빠지는 것은 안 된다.
 *
 * <p>계약: 받는 쪽({@code sink})은 막으면 안 된다. {@link #pollOnce} 는 한 스레드에서만 부른다.
 */
final class SessionListFeed {

    // marked_at 은 쓰는 트랜잭션의 시각이라, 늦게 커밋한 줄이 이미 본 가장 늦은 값보다 앞설 수 있다 — 그만큼 겹쳐 다시 읽는다.
    static final Duration OVERLAP = Duration.ofSeconds(5);
    private static final LocalDateTime FLOOR = LocalDateTime.of(1970, 1, 1, 0, 0);

    private final QuringSessionMemberRepository members;
    private final TransactionTemplate tx;
    private final Map<String, List<Consumer<ListSignal>>> sinks = new ConcurrentHashMap<>();
    // 사람×Session 마다 이 인스턴스가 마지막으로 알린 줄 — 겹쳐 읽은 줄을 다시 알리지 않게.
    private final Map<String, Seen> seen = new ConcurrentHashMap<>();
    // 사람마다 지금 참가자인 Session — 지워져 줄째 사라진 Session 은 바뀐 줄로 보이지 않아 수로 알아챈다.
    private final Map<String, Set<String>> active = new ConcurrentHashMap<>();
    // 사람마다 스트림을 열 때 정한 시작점 — since 는 모두가 함께 써서, 먼저 연 사람의 것이 오래됐으면 나중 사람의 묵은 줄까지 읽힌다.
    private final Map<String, LocalDateTime> startedFrom = new ConcurrentHashMap<>();
    private LocalDateTime since;

    private record Seen(LocalDateTime markedAt, LocalDateTime readAt) {
    }

    SessionListFeed(QuringSessionMemberRepository members, TransactionTemplate tx) {
        this.members = members;
        this.tx = tx;
    }

    /** @return 구독을 끊는다. 두 번 불러도 된다 */
    synchronized Runnable attach(String person, Consumer<ListSignal> sink) {
        // 첫 따라잡기가 아니라 여기서 정한다 — 그 사이 다른 인스턴스가 적은 바뀜도 첫 따라잡기가 알리게.
        LocalDateTime last = tx.execute(s -> members.lastMark(List.of(person)));
        LocalDateTime from = last == null ? FLOOR : last.minus(OVERLAP);
        if (since == null) {
            since = from;
        }
        List<Consumer<ListSignal>> of = sinks.compute(person, (k, v) -> {
            List<Consumer<ListSignal>> list = v == null ? new CopyOnWriteArrayList<>() : v;
            list.add(sink);
            return list;
        });
        if (of.size() == 1) {
            startedFrom.put(person, from);
            active.put(person, activeOf(List.of(person)).getOrDefault(person, Set.of()));
        }
        return () -> sinks.computeIfPresent(person, (k, v) -> {
            v.remove(sink);
            if (v.isEmpty()) {
                active.remove(person);
                startedFrom.remove(person);
                return null;
            }
            return v;
        });
    }

    Set<String> watched() {
        return Set.copyOf(sinks.keySet());
    }

    /** 이 인스턴스가 줄에 바뀜을 적었다 — 그 줄의 사람에게 알린다. */
    void changed(Collection<QuringSessionMember> rows) {
        for (QuringSessionMember row : rows) {
            note(row);
            send(row.getMemberId(), new ListSignal(row.getSessionId(), null));
        }
    }

    /** 이 인스턴스가 읽음 표시를 앞으로 옮겼다. */
    void read(QuringSessionMember row) {
        // 알린 줄로 기억하지 않는다 — 읽음이 marked_at 을 덮어써, 다른 인스턴스가 그 앞에 적은 바뀜이 있었는지 이 줄로는 알 수 없다.
        // 다음 따라잡기가 바뀜으로 한 번 더 알린다.
        if (row.getReadAt() != null) {
            send(row.getMemberId(), new ListSignal(row.getSessionId(), millis(row.getReadAt())));
        }
    }

    /** Session 이 줄째 지워졌다 — 적을 줄이 없어 바로 알린다. */
    void gone(String sessionId, Collection<String> people) {
        for (String person : people) {
            send(person, new ListSignal(sessionId, null));
        }
    }

    /**
     * 열린 목록 스트림이 있는 사람들의 줄 가운데 다른 인스턴스가 바뀜을 적은 것을 읽어 알린다. 열린 스트림이 없으면 질의하지 않는다.
     *
     * @return 알린 줄의 수
     */
    synchronized int pollOnce() {
        Set<String> people = watched();
        if (people.isEmpty()) {
            since = null;
            seen.clear();
            return 0;
        }
        int sent = 0;
        LocalDateTime newest = null;
        for (QuringSessionMember row : markedSince(people)) {
            newest = newest == null || row.getMarkedAt().isAfter(newest) ? row.getMarkedAt() : newest;
            if (!row.getMarkedAt().isAfter(startedFrom.getOrDefault(row.getMemberId(), FLOOR))) {
                continue;
            }
            Seen prev = seen.get(key(row.getSessionId(), row.getMemberId()));
            if (prev != null && !row.getMarkedAt().isAfter(prev.markedAt())) {
                continue;
            }
            send(row.getMemberId(), new ListSignal(row.getSessionId(), null));
            if (row.getReadAt() != null && (prev == null || prev.readAt() == null
                    || row.getReadAt().isAfter(prev.readAt()))) {
                send(row.getMemberId(), new ListSignal(row.getSessionId(), millis(row.getReadAt())));
            }
            note(row);
            sent++;
        }
        if (newest != null && newest.minus(OVERLAP).isAfter(since)) {
            since = newest.minus(OVERLAP);
            LocalDateTime floor = since;
            seen.values().removeIf(s -> !s.markedAt().isAfter(floor));
        }
        return sent + catchRemoved(people);
    }

    // 참가자인 Session 의 수가 기억과 다른 사람만 다시 읽어 빠진 Session 을 알린다.
    private int catchRemoved(Set<String> people) {
        Map<String, Long> counts = new HashMap<>();
        for (Object[] row : tx.execute(s -> members.activeCounts(people))) {
            counts.put((String) row[0], ((Number) row[1]).longValue());
        }
        int sent = 0;
        for (String person : people) {
            Set<String> known = active.get(person);
            if (known == null || known.size() == counts.getOrDefault(person, 0L)) {
                continue;
            }
            Set<String> now = activeOf(List.of(person)).getOrDefault(person, Set.of());
            for (String sessionId : known) {
                if (!now.contains(sessionId)) {
                    send(person, new ListSignal(sessionId, null));
                    sent++;
                }
            }
            active.computeIfPresent(person, (k, v) -> now);
        }
        return sent;
    }

    private List<QuringSessionMember> markedSince(Set<String> people) {
        LocalDateTime from = since;
        return tx.execute(s -> members.markedSince(people, from));
    }

    private Map<String, Set<String>> activeOf(Collection<String> people) {
        Map<String, Set<String>> out = new HashMap<>();
        for (Object[] row : tx.execute(s -> members.activeSessions(people))) {
            out.computeIfAbsent((String) row[0], k -> new HashSet<>()).add((String) row[1]);
        }
        return out;
    }

    private void note(QuringSessionMember row) {
        if (row.getMarkedAt() == null) {
            return;
        }
        seen.merge(key(row.getSessionId(), row.getMemberId()), new Seen(row.getMarkedAt(), row.getReadAt()),
                (a, b) -> b.markedAt().isAfter(a.markedAt()) ? b : a);
    }

    private void send(String person, ListSignal signal) {
        List<Consumer<ListSignal>> of = sinks.get(person);
        if (of == null) {
            return;
        }
        for (Consumer<ListSignal> sink : of) {
            try {
                sink.accept(signal);
            } catch (RuntimeException e) {
                // 한 스트림의 실패가 다른 스트림을 막지 않는다 — 그 스트림은 스스로 닫는다.
                of.remove(sink);
            }
        }
    }

    private static String key(String sessionId, String person) {
        return sessionId + "\n" + person;
    }

    static long millis(LocalDateTime at) {
        return at.toInstant(ZoneOffset.UTC).toEpochMilli();
    }
}
