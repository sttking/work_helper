package com.daquv.quviagent.account;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 로그인 id 하나에 실패가 거듭되면 그 id 를 잠시 멈춘다. 비밀번호를 확인하는 문(로그인·비밀번호 변경)이 한 인스턴스를
 * 공유하고, 2차 인증 코드는 {@link #separateCount()} 로 표가 따로다.
 *
 * <p>계약: 멈춘 id 의 시도는 비밀번호를 보기 전에 거절하고 세지 않는다. 상태는 인스턴스 메모리라 재시작하면
 * 비고, 다중 인스턴스에서는 인스턴스마다 한도가 선다.
 */
@Slf4j
@Component
public class LoginAttemptGuard {

    /** 없는 id 를 계속 바꿔 대는 시도가 메모리를 키우지 못하게 하는 상한 — 넘으면 가장 오래된 id 를 내보내고 센다. */
    private static final int MAX_TRACKED_IDS = 10_000;

    /** `user_id` 열의 길이 — 이보다 긴 id 는 있을 수 없으니 키로 쓰지 않는다. */
    private static final int MAX_ID_LENGTH = 100;

    /** 가득 찬 채 실패가 몰릴 때 매번 전체를 훑지 않게 하는 청소 간격. */
    private static final Duration SWEEP_INTERVAL = Duration.ofSeconds(10);

    private final int maxFailures;
    private final Duration window;
    private final Duration pause;
    private final Clock clock;
    private final int maxTrackedIds;
    private final Map<String, Entry> entries = new ConcurrentHashMap<>();
    private volatile Instant lastSweep = Instant.MIN;

    @Autowired
    public LoginAttemptGuard(
            @Value("${quvi.agent.login.pause.max-failures:5}") int maxFailures,
            @Value("${quvi.agent.login.pause.window-minutes:15}") long windowMinutes,
            @Value("${quvi.agent.login.pause.pause-minutes:5}") long pauseMinutes) {
        this(maxFailures, Duration.ofMinutes(windowMinutes), Duration.ofMinutes(pauseMinutes), Clock.systemUTC());
    }

    LoginAttemptGuard(int maxFailures, Duration window, Duration pause, Clock clock) {
        this(maxFailures, window, pause, clock, MAX_TRACKED_IDS);
    }

    LoginAttemptGuard(int maxFailures, Duration window, Duration pause, Clock clock, int maxTrackedIds) {
        this.maxFailures = maxFailures;
        this.window = window;
        this.pause = pause;
        this.clock = clock;
        this.maxTrackedIds = maxTrackedIds;
    }

    /** 같은 한도를 쓰되 표가 따로인 새 guard — 접두사로 키만 가르면 그 접두사로 시작하는 id 가 두 횟수를 섞는다. */
    public LoginAttemptGuard separateCount() {
        return new LoginAttemptGuard(maxFailures, window, pause, clock, maxTrackedIds);
    }

    /** 0 이하면 끈 것이다 — 배포가 끌 수 있어야 기존 동작으로 되돌린다. */
    private boolean enabled() {
        return maxFailures > 0;
    }

    public boolean isPaused(String userId) {
        if (!enabled()) {
            return false;
        }
        Instant now = clock.instant();
        Entry e = entries.get(key(userId));
        return e != null && e.pausedAt(now);
    }

    /** 멈춘 id 면 {@link Paused} 를 던진다 — 한 번 멈춘 동안 처음 거절만 {@link Paused#first()} 다. */
    public void requireNotPaused(String userId) {
        if (!isPaused(userId)) {
            return;
        }
        Instant now = clock.instant();
        boolean[] first = {false};
        entries.computeIfPresent(key(userId), (k, e) -> {
            if (e.pausedAt(now) && !e.refused()) {
                first[0] = true;
                return new Entry(e.failures(), e.pausedUntil(), true);
            }
            return e;
        });
        log.warn("login attempt refused while paused: userId={}", loggable(userId));
        throw new Paused(first[0]);
    }

    /** 멈춘 id 의 거절. 감사는 멈춘 동안 처음 거절 하나만 남긴다 — 멈춘 주소를 끝없이 두드려도 줄이 끝없이 늘지 않게. */
    public static final class Paused extends AuthRejected {
        private final boolean first;

        Paused(boolean first) {
            super(PAUSED, 429, "too many failed attempts; try again later");
            this.first = first;
        }

        public boolean first() {
            return first;
        }
    }

    public void recordFailure(String userId) {
        if (!enabled()) {
            return;
        }
        Instant now = clock.instant();
        String k = key(userId);
        if (entries.size() >= maxTrackedIds && !entries.containsKey(k)) {
            makeRoom(now);
        }
        entries.compute(k, (id, e) -> {
            if (e != null && e.pausedAt(now)) {
                return e;
            }
            Instant from = now.minus(window);
            List<Instant> failures = new ArrayList<>();
            if (e != null) {
                for (Instant at : e.failures()) {
                    if (!at.isBefore(from)) {
                        failures.add(at);
                    }
                }
            }
            failures.add(now);
            if (failures.size() >= maxFailures) {
                log.warn("login id paused after repeated failures: userId={}, pause={}", loggable(userId), pause);
                return new Entry(List.of(), now.plus(pause), false);
            }
            return new Entry(List.copyOf(failures), null, false);
        });
    }

    public void recordSuccess(String userId) {
        entries.remove(key(userId));
    }

    // 가득 찬 채로 새 id 를 거절하면 가짜 id 로 채워 둔 공격자가 진짜 id 를 세지 않게 만든다 — 거절하지 않고
    // 비운다. 멈춘 id 는 마지막까지 남기고, 실패만 쌓인 id 는 마지막 실패가 가장 오래된 것부터 내보낸다.
    private void makeRoom(Instant now) {
        if (Duration.between(lastSweep, now).compareTo(SWEEP_INTERVAL) >= 0) {
            lastSweep = now;
            sweep(now);
        }
        if (entries.size() < maxTrackedIds) {
            return;
        }
        String victim = null;
        Entry victimEntry = null;
        boolean victimPaused = true;
        Instant victimAt = null;
        for (Map.Entry<String, Entry> en : entries.entrySet()) {
            Entry e = en.getValue();
            boolean paused = e.pausedAt(now);
            Instant at = paused ? e.pausedUntil() : e.lastFailure();
            if (at == null) {
                victim = en.getKey();
                victimEntry = e;
                break;
            }
            boolean better = victim == null || (victimPaused && !paused)
                    || (victimPaused == paused && at.isBefore(victimAt));
            if (better) {
                victim = en.getKey();
                victimEntry = e;
                victimPaused = paused;
                victimAt = at;
            }
        }
        if (victim != null) {
            entries.remove(victim, victimEntry);
        }
    }

    private void sweep(Instant now) {
        Instant from = now.minus(window);
        entries.entrySet().removeIf(en -> {
            Entry e = en.getValue();
            Instant last = e.lastFailure();
            return !e.pausedAt(now) && (last == null || last.isBefore(from));
        });
    }

    // 대소문자만 다른 id 로 한도를 돌아가지 못하게 접는다. 길이는 잘라 표의 크기가 id 길이에 매이지 않게 한다.
    private static String key(String userId) {
        return userId == null ? "" : truncated(userId.trim().toLowerCase(Locale.ROOT));
    }

    // 인증 전의 입력이라 제어 문자가 낀 값이 로그에서 줄을 위조하지 못하게 걷고 길이를 자른다.
    public static String loggable(String userId) {
        return userId == null ? null : truncated(userId.replaceAll("\\p{Cntrl}", " "));
    }

    private static String truncated(String id) {
        return id.length() > MAX_ID_LENGTH ? id.substring(0, MAX_ID_LENGTH) : id;
    }

    // 불변이라 compute 밖의 읽기(isPaused·makeRoom·sweep)가 잠금 없이 한 시점의 값을 본다. 바꿀 때는
    // compute 안에서 새 Entry 로 갈아 끼운다 — 그래야 remove(key, entry)·removeIf 가 본 값이 그새 바뀌었으면
    // 지우지 않는다. 필드를 고치는 가변 Entry 로 돌리면 이 두 보장이 함께 깨진다.
    private record Entry(List<Instant> failures, Instant pausedUntil, boolean refused) {
        boolean pausedAt(Instant now) {
            return pausedUntil != null && now.isBefore(pausedUntil);
        }

        Instant lastFailure() {
            return failures.isEmpty() ? null : failures.get(failures.size() - 1);
        }
    }
}
