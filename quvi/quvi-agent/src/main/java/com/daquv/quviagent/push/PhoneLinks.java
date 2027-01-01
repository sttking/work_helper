package com.daquv.quviagent.push;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.support.JsonMappers;

import lombok.extern.slf4j.Slf4j;

/**
 * 이 인스턴스에 연결된 휴대폰들. 알릴 일은 DB 에서 읽는다 — 적은 인스턴스와 연결을 쥔 인스턴스가 달라도 가고, 끊겼다 붙은 휴대폰은 받지 못한
 * 것부터 받는다.
 *
 * <p>계약: 연결 하나에는 같은 일을 한 번 보내고, 휴대폰이 받았다고 답한 일은 어느 연결로도 다시 보내지 않는다. 답이 오는 길에 끊겨 다시 간 것은
 * 휴대폰이 제 기록으로 거른다.
 *
 * <p>invariant: 등록이 사라지거나(로그아웃·다른 사람·비밀번호 변경) 계정이 막힌 휴대폰의 연결은 {@link #RECHECK} 안에 끊기고, 그 전에도 보내기
 * 직전에 다시 본다. 새 턴을 열지 않는 인스턴스는 휴대폰을 쥐고 있지 않는다 — 놓아주면 앱이 새 인스턴스로 붙는다.
 */
@Slf4j
final class PhoneLinks {

    static final int EVERY_MIN_S = 45;
    static final int EVERY_MAX_S = 900;
    private static final Duration RECHECK = Duration.ofSeconds(10);
    // 방금 생긴 일은 울릴지를 막 정한 것이다.
    private static final Duration JUST_NOW = Duration.ofSeconds(10);
    private static final long ANSWER_WITHIN_MS = 60_000;

    static final class Link {
        final PhoneStore.Phone phone;
        final WebSocketSession session;
        private final long everyMs;
        private final Set<String> sent = ConcurrentHashMap.newKeySet();
        private volatile long heardAt;
        private volatile long wroteAt;
        private int leaving;

        Link(PhoneStore.Phone phone, WebSocketSession session, int everyS, long now) {
            this.phone = phone;
            this.session = session;
            this.everyMs = 1000L * Math.max(EVERY_MIN_S, Math.min(EVERY_MAX_S, everyS));
            this.heardAt = now;
            this.wroteAt = now;
        }
    }

    private final PhoneStore store;
    private final Predicate<String> usable;
    private final BooleanSupplier serving;
    private final BooleanSupplier takesPhones;
    private final Clock clock;
    private final long lookMs;
    private final Map<String, Link> links = new ConcurrentHashMap<>();
    private final AtomicBoolean nudged = new AtomicBoolean();
    private volatile Predicate<PhoneStore.Notice> stands = n -> true;
    private volatile ScheduledExecutorService worker;
    private Instant recheckedAt = Instant.EPOCH;

    /**
     * @param usable      그 사람의 계정을 쓸 수 있는가
     * @param takesPhones 이 인스턴스가 휴대폰을 쥐어도 되는가
     * @param lookMs      다른 인스턴스가 적은 일을 보는 간격
     */
    PhoneLinks(PhoneStore store, Predicate<String> usable, BooleanSupplier serving, BooleanSupplier takesPhones, Clock clock,
               long lookMs) {
        this.store = store;
        this.usable = usable;
        this.serving = serving;
        this.takesPhones = takesPhones;
        this.clock = clock;
        this.lookMs = lookMs;
    }

    static PhoneLinks of(PhoneStore store, Accounts accounts, BooleanSupplier serving, BooleanSupplier takesPhones, long lookMs) {
        return new PhoneLinks(store, id -> accounts.usable(id).isPresent(), serving, takesPhones, Clock.systemUTC(), lookMs);
    }

    void start() {
        worker = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "phone-links");
            t.setDaemon(true);
            return t;
        });
        worker.scheduleWithFixedDelay(this::look, lookMs, lookMs, TimeUnit.MILLISECONDS);
    }

    void stop() {
        if (worker != null) {
            worker.shutdownNow();
        }
        links.values().forEach(l -> close(l, CloseStatus.SERVICE_RESTARTED));
    }

    /** 떨어져 있던 휴대폰에 늦게 보내기 전에 그 일이 아직 알릴 것인지 묻는 곳. */
    void onlyWhat(Predicate<PhoneStore.Notice> stands) {
        this.stands = stands;
    }

    Link add(PhoneStore.Phone phone, WebSocketSession session, int everyS) {
        Link link = new Link(phone, session, everyS, clock.millis());
        link.sent.addAll(store.received(phone.id()));
        store.linked(phone.id());
        Link before = links.put(phone.id(), link);
        if (before != null) {
            close(before, CloseStatus.NORMAL);
        }
        nudge();
        return link;
    }

    void remove(Link link) {
        links.remove(link.phone.id(), link);
    }

    void heard(Link link) {
        link.heardAt = clock.millis();
        store.linked(link.phone.id());
    }

    void received(Link link, String noticeId, String outcome) {
        link.heardAt = clock.millis();
        if (link.sent.contains(noticeId)) {
            store.received(link.phone.id(), noticeId, outcome);
        }
    }

    /** 새 일이 적혔다 — 다음 볼 때를 기다리지 않는다. */
    void nudge() {
        ScheduledExecutorService now = worker;
        if (now == null || links.isEmpty() || !nudged.compareAndSet(false, true)) {
            return;
        }
        try {
            now.execute(() -> {
                nudged.set(false);
                look();
            });
        } catch (RuntimeException e) {
            // 멈추는 중이다.
            nudged.set(false);
        }
    }

    synchronized void look() {
        try {
            if (links.isEmpty()) {
                return;
            }
            if (!serving.getAsBoolean()) {
                links.values().forEach(l -> close(l, CloseStatus.SERVICE_RESTARTED));
                return;
            }
            Instant now = clock.instant();
            if (!recheckedAt.plus(RECHECK).isAfter(now)) {
                recheckedAt = now;
                recheck();
            }
            send();
            beat(now.toEpochMilli());
        } catch (RuntimeException e) {
            log.warn("[push] 연결된 휴대폰에 알릴 것을 보지 못했다: {}", e.toString());
        }
    }

    private void recheck() {
        List<Link> all = List.copyOf(links.values());
        Map<String, String> still = store.stillOf(all.stream().map(l -> l.phone.id()).toList());
        Set<String> barred = all.stream().map(l -> l.phone.person()).distinct().filter(usable.negate()).collect(Collectors.toSet());
        boolean stays = takesPhones.getAsBoolean();
        for (Link link : all) {
            if (changed(link, still)) {
                continue;
            }
            if (barred.contains(link.phone.person())) {
                close(link, CloseStatus.POLICY_VIOLATION);
            } else if (stays) {
                link.leaving = 0;
            } else if (++link.leaving > 1) {
                // 자리가 막 옮겨진 순간에는 앞의 proxy 가 아직 이쪽을 가리킨다.
                close(link, CloseStatus.SERVICE_RESTARTED);
            }
        }
    }

    // 끝난 등록이면 끊고, 그 앱이 다른 사람의 것이 됐으면 새 사람으로 다시 붙게 한다.
    private boolean changed(Link link, Map<String, String> still) {
        String person = still.get(link.phone.id());
        if (link.phone.person().equals(person)) {
            return false;
        }
        close(link, person == null ? CloseStatus.POLICY_VIOLATION : CloseStatus.SERVICE_RESTARTED);
        return true;
    }

    private void send() {
        List<Link> all = List.copyOf(links.values());
        Map<String, List<PhoneStore.Notice>> pending = store.pending(
                all.stream().map(l -> l.phone.person()).collect(Collectors.toSet()));
        Map<String, Boolean> stood = new ConcurrentHashMap<>();
        Map<String, String> still = null;
        for (Link link : all) {
            for (PhoneStore.Notice notice : pending.getOrDefault(link.phone.person(), List.of())) {
                if (link.sent.contains(notice.id()) || notice.at().isBefore(link.phone.since())) {
                    continue;
                }
                if (still == null) {
                    still = store.stillOf(all.stream().map(l -> l.phone.id()).toList());
                }
                if (changed(link, still)) {
                    break;
                }
                link.sent.add(notice.id());
                boolean fresh = notice.at().plus(JUST_NOW).isAfter(clock.instant());
                if (fresh || stood.computeIfAbsent(notice.id(), id -> stands.test(notice))) {
                    write(link, JsonMappers.DEFAULT.createObjectNode().put("type", "notice").put("id", notice.id())
                            .put("kind", notice.kind().wire()).put("path", notice.path()).toString());
                }
            }
        }
    }

    private void beat(long now) {
        for (Link link : List.copyOf(links.values())) {
            if (link.wroteAt > link.heardAt && now - link.wroteAt > ANSWER_WITHIN_MS) {
                // 휴대폰이 망에서 사라지면 닫힘이 오지 않는다. 놓아야 다음에 붙을 때 다시 보낸다.
                close(link, CloseStatus.SESSION_NOT_RELIABLE);
            } else if (now - Math.max(link.heardAt, link.wroteAt) >= link.everyMs) {
                write(link, "{\"type\":\"beat\"}");
            }
        }
    }

    private void write(Link link, String frame) {
        try {
            // 답이 오기 전에 이어 보낸 것이 기다리는 때를 뒤로 밀지 않게 한다.
            if (link.wroteAt <= link.heardAt) {
                link.wroteAt = Math.max(clock.millis(), link.heardAt + 1);
            }
            link.session.sendMessage(new TextMessage(frame));
        } catch (IOException | RuntimeException e) {
            close(link, CloseStatus.SESSION_NOT_RELIABLE);
        }
    }

    private void close(Link link, CloseStatus status) {
        remove(link);
        try {
            link.session.close(status);
        } catch (IOException | RuntimeException e) {
            // 이미 닫혔다.
        }
    }
}
