package com.daquv.quviagent.usage;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.function.UnaryOperator;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

import lombok.extern.slf4j.Slf4j;

/**
 * 오케스트레이터 계정이 자기 사용 창을 얼마나 썼는지의 이력 — 읽을 때마다 그 5분의 줄에 접는다.
 *
 * <p>invariant: 5분의 값은 그 사이 읽은 것 가운데 가장 큰 값이고, 읽지 못한 5분은 줄이 없다(0 이 아니다). 여러 인스턴스가 같은 값을 적어도
 * 줄은 하나다.
 */
@Slf4j
@Service
public class AccountUsageHistory {

    public static final String FIVE_HOUR = "five_hour";
    public static final String SEVEN_DAY = "seven_day";
    public static final String PRIMARY = "primary";
    public static final String SECONDARY = "secondary";

    static final int ATTEMPTS = 5;
    static final Duration BUCKET = Duration.ofMinutes(5);
    // 리셋 시각은 읽을 때마다 몇 초씩 달라질 수 있다 — 이만큼 넘게 옮겨 가야 새 주기다.
    private static final Duration NEW_CYCLE = Duration.ofMinutes(30);

    // 긴 기간을 한 번에 메모리에 올리지 않는다.
    private static final Duration READ_SLICE = Duration.ofDays(14);

    private final QuringAccountUsageRepository rows;
    private final TransactionTemplate tx;

    @Autowired
    AccountUsageHistory(QuringAccountUsageRepository rows, PlatformTransactionManager transactionManager) {
        this.rows = rows;
        this.tx = new TransactionTemplate(transactionManager);
    }

    /**
     * 읽은 값 하나를 적는다. 적지 못해도 던지지 않는다 — 이력은 풀이 도는 데 쓰이지 않는다.
     *
     * @param orchestrator 풀의 이름({@code claude}·{@code codex})
     * @param percent      쓴 만큼(%). 모르면 null 이고 아무것도 적지 않는다
     * @param resetAt      창이 끝나는 때. 모르면 null
     */
    public void record(String orchestrator, String account, String window, Integer percent, Instant resetAt, Instant at) {
        if (percent == null) {
            return;
        }
        try {
            for (int attempt = 1; ; attempt++) {
                try {
                    if (!fold(orchestrator, account, window, percent, resetAt, at)) {
                        insert(orchestrator, account, window, percent, resetAt, at);
                    }
                    return;
                } catch (PessimisticLockingFailureException e) {
                    // MySQL·MariaDB 는 없는 줄을 잠그는 두 인스턴스가 함께 넣으려 하면 한쪽을 교착으로 되돌린다 — 다시 하면 줄이 있다.
                    if (attempt == ATTEMPTS) {
                        throw e;
                    }
                }
            }
        } catch (DataAccessException | TransactionException e) {
            // 연결을 얻지 못한 것은 DataAccessException 이 아니라 TransactionException 으로 온다.
            log.warn("[usage-history] {} account {} {} could not be recorded: {}", orchestrator, account, window, e.toString());
        }
    }

    /** 한 칸의 값 — 가장 큰 값과, 그 값이 속한 주기가 끝나는 때(모르면 null). */
    public record Point(int usedPercent, Instant resetAt) {
    }

    /** 계정의 창 하나가 지나온 길 — 읽지 못한 칸은 {@code points} 에 없다. */
    public record Series(String orchestrator, String account, String window, SortedMap<Instant, Point> points) {
    }

    /**
     * {@code from} 부터 {@code to} 앞까지를 {@code bucketOf} 의 칸으로 접는다 — 칸의 값은 그 안의 가장 큰 값이다. 풀에서 뺀 계정도 있다.
     */
    public List<Series> read(Instant from, Instant to, UnaryOperator<Instant> bucketOf) {
        Map<List<String>, Series> out = new TreeMap<>(Comparator.comparing((List<String> k) -> String.join("\u0000", k)));
        for (Instant start = from; start.isBefore(to); start = start.plus(READ_SLICE)) {
            Instant end = start.plus(READ_SLICE).isBefore(to) ? start.plus(READ_SLICE) : to;
            for (Object[] row : rows.between(utc(start), utc(end))) {
                List<String> key = List.of((String) row[0], (String) row[1], (String) row[2]);
                Point point = new Point((Integer) row[4], instant((LocalDateTime) row[5]));
                out.computeIfAbsent(key, k -> new Series(k.get(0), k.get(1), k.get(2), new TreeMap<>())).points()
                        .merge(bucketOf.apply(instant((LocalDateTime) row[3])), point,
                                (a, b) -> b.usedPercent() >= a.usedPercent() ? b : a);
            }
        }
        return List.copyOf(out.values());
    }

    /** 남아 있는 가장 이른 칸 — 이력이 없으면 비어 있다. */
    public Optional<Instant> since() {
        return Optional.ofNullable(instant(rows.firstBucket()));
    }

    private void insert(String orchestrator, String account, String window, int percent, Instant resetAt, Instant at) {
        try {
            tx.executeWithoutResult(status -> rows.saveAndFlush(QuringAccountUsage.builder().orchestrator(orchestrator)
                    .accountName(account).windowName(window).bucketStart(bucket(at)).usedPercent(percent)
                    .resetAt(utc(resetAt)).readAt(utc(at)).build()));
        } catch (DataIntegrityViolationException e) {
            // 다른 인스턴스가 이 5분의 줄을 먼저 넣었다.
            fold(orchestrator, account, window, percent, resetAt, at);
        }
    }

    private boolean fold(String orchestrator, String account, String window, int percent, Instant resetAt, Instant at) {
        return Boolean.TRUE.equals(tx.execute(status -> rows.locked(orchestrator, account, window, bucket(at)).map(row -> {
            LocalDateTime reset = utc(resetAt);
            LocalDateTime seen = row.getResetAt();
            if (reset != null && seen != null && reset.isAfter(seen.plus(NEW_CYCLE))) {
                // 이 5분 사이에 새 주기가 시작됐다 — 지난 주기의 큰 값을 새 주기의 것으로 두지 않는다.
                row.replace(percent, reset, utc(at));
            } else if (reset == null || seen == null || !reset.isBefore(seen.minus(NEW_CYCLE))) {
                row.replace(Math.max(percent, row.getUsedPercent()), reset != null ? reset : seen, utc(at));
            }
            return true;
        }).orElse(false)));
    }

    private static LocalDateTime bucket(Instant at) {
        long step = BUCKET.toSeconds();
        return utc(Instant.ofEpochSecond(Math.floorDiv(at.getEpochSecond(), step) * step));
    }

    private static LocalDateTime utc(Instant at) {
        // 칸의 정밀도가 DBMS 마다 달라 초까지만 적는다.
        return at == null ? null : LocalDateTime.ofInstant(at.truncatedTo(ChronoUnit.SECONDS), ZoneOffset.UTC);
    }

    private static Instant instant(LocalDateTime at) {
        return at == null ? null : at.toInstant(ZoneOffset.UTC);
    }
}
