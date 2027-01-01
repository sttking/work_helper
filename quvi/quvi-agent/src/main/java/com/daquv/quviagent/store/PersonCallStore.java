package com.daquv.quviagent.store;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiFunction;

import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.settings.QuietHours;

/**
 * 에이전트가 사람을 부른 것 — 그 사람의 열린 화면들이 하나씩 답하고, 많아야 한 화면이 울린다.
 *
 * <p>불변식: {@link #WATCHING} 이나 {@link #RANG} 으로 맺은 것은 다시 바뀌지 않는다. {@link #OFF} 는 맺은 것이 아니다 — 울릴 수 있는
 * 다른 화면이 뒤에 울릴 수 있다. {@link #RINGS_FOR} 가 지난 것은 아무 화면도 울리지 않는다. 그 사람이 울리지 말라고 한 시간에 연 것은 처음부터
 * {@link #QUIET} 로 맺어 있어 아무 화면에도 가지 않고, 그 시간이 끝나도 울리지 않는다.
 */
public class PersonCallStore {

    public static final String OPEN = "open";
    public static final String OFF = "off";
    public static final String WATCHING = "watching";
    public static final String RANG = "rang";
    public static final String QUIET = "quiet";
    public static final List<String> ANSWERS = List.of(WATCHING, RANG, OFF);

    static final Duration RINGS_FOR = Duration.ofSeconds(60);
    private static final Duration KEPT = Duration.ofDays(7);

    public record Call(String id, String sessionId, Instant at) {
    }

    private final QuringPersonCallRepository calls;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final BiFunction<String, Instant, Optional<QuietHours.Window>> quietHours;

    /** @param quietHours 사람과 때 → 그때 이어지고 있거나 다음에 올, 울리지 않는 시간 */
    PersonCallStore(QuringPersonCallRepository calls, PlatformTransactionManager transactionManager, Clock clock,
                    BiFunction<String, Instant, Optional<QuietHours.Window>> quietHours) {
        this.quietHours = quietHours;
        this.calls = calls;
        this.tx = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    /** @return 부름의 id */
    public String open(String person, String sessionId) {
        String id = UUID.randomUUID().toString();
        LocalDateTime now = now();
        boolean quiet = quietNow(person).isPresent();
        tx.executeWithoutResult(status -> {
            calls.removeBefore(person, now.minus(KEPT));
            calls.save(new QuringPersonCall(id, person, sessionId, quiet ? QUIET : OPEN, now, quiet ? now : null));
        });
        return id;
    }

    /** 이어지고 있거나 다음에 올, 그 사람의 울리지 않는 시간. 정하지 않았으면 없다. */
    public Optional<QuietHours.Window> quietHours(String person) {
        return quietHours.apply(person, clock.instant());
    }

    /** 지금이 그 사람의 울리지 않는 시간이면 그 시간. */
    public Optional<QuietHours.Window> quietNow(String person) {
        return quietHours(person).filter(window -> window.covers(clock.instant()));
    }

    /** 부른 말이 서지 못했다. */
    public void withdraw(String callId) {
        tx.executeWithoutResult(status -> calls.remove(callId));
    }

    public List<Call> open(String person) {
        return tx.execute(status -> calls.open(person, now().minus(RINGS_FOR)).stream()
                .map(c -> new Call(c.getCallId(), c.getSessionId(), c.getCreatedAt().toInstant(ZoneOffset.UTC))).toList());
    }

    /** @return 이 화면이 울려야 하는가 */
    public boolean answer(String person, String callId, String outcome) {
        return Boolean.TRUE.equals(tx.execute(status -> {
            if (OFF.equals(outcome)) {
                calls.cannotRing(callId, person);
                return false;
            }
            LocalDateTime now = now();
            return calls.settle(callId, person, outcome, now, now.minus(RINGS_FOR)) == 1 && RANG.equals(outcome);
        }));
    }

    /** {@link #OPEN}·{@link #OFF}·{@link #WATCHING}·{@link #RANG}·{@link #QUIET}. 없으면 {@link #OPEN} */
    public String statusOf(String callId) {
        return tx.execute(status -> calls.statusOf(callId).orElse(OPEN));
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }
}
