package com.daquv.quvi.service.sl.codemapping;

import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import org.springframework.scheduling.support.CronExpression;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Code Mapping 의 자동 수집 시점 — {@code manual} 이거나 Spring cron(초 분 시 일 월 요일, 서버 시간대) 하나.
 *
 * <p>화면의 주기·매일·매주·매월은 cron 으로 접혀 저장된다 — 저장 형식이 둘이면 스케줄러와 화면이 각자
 * 해석하다 어긋난다.
 */
public final class CollectionSchedule {

    public static final String MANUAL = "manual";

    // column 폭(VARCHAR(20)). 넓히려면 changeset 이 든다 — 화면이 만드는 cron 은 이 안에 든다.
    static final int MAX_LENGTH = 20;

    private CollectionSchedule() {
    }

    public static boolean isManual(String schedule) {
        return schedule == null || schedule.isBlank() || MANUAL.equalsIgnoreCase(schedule.strip());
    }

    /** 저장 전 판정. null 은 "바꾸지 않음" 이라 통과한다. */
    public static void requireValid(String schedule) {
        if (schedule == null || isManual(schedule)) return;
        String cron = schedule.strip();
        if (cron.length() > MAX_LENGTH) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "자동 수집 cron 은 " + MAX_LENGTH + "자 이내여야 합니다: " + cron);
        }
        if (!CronExpression.isValidExpression(cron)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "자동 수집 cron 을 읽을 수 없습니다(초 분 시 일 월 요일): " + cron);
        }
    }

    /** {@link #requireValid} 가 받는 켜진 시점인가 — manual 은 false. */
    public static boolean isValid(String schedule) {
        if (isManual(schedule)) return false;
        String cron = schedule.strip();
        return cron.length() <= MAX_LENGTH && CronExpression.isValidExpression(cron);
    }

    /**
     * {@code now} 뒤에 이 cron 이 맞는 시각 {@code count} 개까지 — 마지막 수집과 무관한 cron 자체의 시각이다. 맞는 날이 없는
     * cron(2월 30일 등)이면 그만큼 짧다. 켜진 시점이 아니거나 읽을 수 없으면 빈 목록.
     */
    public static List<LocalDateTime> upcoming(String schedule, LocalDateTime now, int count) {
        List<LocalDateTime> times = new ArrayList<>();
        if (!isValid(schedule)) return times;
        CronExpression cron = CronExpression.parse(schedule.strip());
        LocalDateTime at = now;
        while (times.size() < count && (at = cron.next(at)) != null) {
            times.add(at);
        }
        return times;
    }

    /**
     * 첫 회차가 {@code first}({@link #nextAfter} 의 값)일 때 실제로 도는 회차 {@code count} 개. 지난 시점은 다음 틱에 돌므로
     * {@code now} 로 당기고, 그 뒤는 돈 시각 뒤의 첫 예약 시점이다 — 한 번도 수집하지 않았으면 지금, 그다음은 cron 의 시각.
     */
    public static List<LocalDateTime> runsFrom(String schedule, LocalDateTime first, LocalDateTime now, int count) {
        List<LocalDateTime> times = new ArrayList<>();
        if (!isValid(schedule) || first == null) return times;
        LocalDateTime at = first.isBefore(now) ? now : first;
        times.add(at);
        times.addAll(upcoming(schedule, at, count - 1));
        return times;
    }

    /** 저장 형식으로 — 비거나 manual 이면 {@link #MANUAL}. */
    public static String normalize(String schedule) {
        return isManual(schedule) ? MANUAL : schedule.strip();
    }

    /**
     * {@code after} 뒤의 첫 예약 시점. manual·읽을 수 없는 값이면 null.
     *
     * <p>계약: {@code after} 가 null(한 번도 수집하지 않음)이면 {@code now} 를 돌려준다 — 값이 없는 매핑은
     * 다음 예약 시점까지 기다리지 않고 곧바로 한 번 모은다.
     */
    public static LocalDateTime nextAfter(String schedule, LocalDateTime after, LocalDateTime now) {
        if (isManual(schedule)) return null;
        String cron = schedule.strip();
        if (!CronExpression.isValidExpression(cron)) return null;
        if (after == null) return now;
        return CronExpression.parse(cron).next(after);
    }
}
