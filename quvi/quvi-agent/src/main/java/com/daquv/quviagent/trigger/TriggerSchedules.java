package com.daquv.quviagent.trigger;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;

import org.springframework.scheduling.support.CronExpression;

/**
 * {@link TriggerSourceKind#SCHEDULE} 의 cron — 여섯 칸(초 분 시 일 월 요일)의 Spring cron 을 늘 Asia/Seoul 로 읽는다. 서버의 시간대와
 * 상관없다. 저장된 시각은 UTC 벽시계다.
 */
final class TriggerSchedules {

    static final ZoneId ZONE = ZoneId.of("Asia/Seoul");
    static final Duration MIN_INTERVAL = Duration.ofMinutes(15);
    // 한 해의 시점을 훑는 상한 — 15분 간격이면 한 해가 35,000 시점이라, 그보다 넉넉하다.
    private static final int SCAN_STEPS = 40_000;

    private TriggerSchedules() {
    }

    static boolean valid(String cron) {
        return cron != null && cron.strip().split("\\s+").length == 6 && CronExpression.isValidExpression(cron.strip());
    }

    /** {@code afterUtc} 뒤의 첫 시점(UTC 벽시계) — 없거나 cron 이 틀리면 null. */
    static LocalDateTime next(String cron, LocalDateTime afterUtc) {
        if (!valid(cron)) {
            return null;
        }
        ZonedDateTime next = CronExpression.parse(cron.strip()).next(afterUtc.atOffset(ZoneOffset.UTC)
                .atZoneSameInstant(ZONE));
        return next == null ? null : next.withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
    }

    /**
     * 앞으로 한 해 안에서 이웃한 두 시점이 {@link #MIN_INTERVAL} 보다 가까우면 그 두 시점(Asia/Seoul)을 말하는 거절 글, 아니면 null.
     * 자정·월 경계에서만 생기는 짧은 간격도 걸린다.
     */
    static String tooDense(String cron, LocalDateTime fromUtc) {
        LocalDateTime end = fromUtc.plusDays(366);
        LocalDateTime previous = next(cron, fromUtc);
        for (int i = 0; previous != null && previous.isBefore(end) && i < SCAN_STEPS; i++) {
            LocalDateTime next = next(cron, previous);
            if (next == null) {
                return null;
            }
            if (Duration.between(previous, next).compareTo(MIN_INTERVAL) < 0) {
                return "the schedule fires at %s and again at %s (Asia/Seoul); fires must be at least %d minutes apart"
                        .formatted(seoul(previous), seoul(next), MIN_INTERVAL.toMinutes());
            }
            previous = next;
        }
        return null;
    }

    static LocalDateTime seoul(LocalDateTime utc) {
        return utc.atOffset(ZoneOffset.UTC).atZoneSameInstant(ZONE).toLocalDateTime();
    }
}
