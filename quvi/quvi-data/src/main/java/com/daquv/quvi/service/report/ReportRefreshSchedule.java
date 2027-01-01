package com.daquv.quvi.service.report;

import com.daquv.quvi.dto.report.ReportRefreshPolicy;
import com.daquv.quvi.util.ProductZone;
import org.springframework.scheduling.support.CronExpression;

import java.time.DayOfWeek;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Locale;

/**
 * "지금 확인할 차례인가"의 판정 하나. 순수 함수라 dispatcher 밖에서 검증된다.
 *
 * <p>표현이 둘이다 — <b>주기</b>(마지막 확인 이후 N초)와 <b>cron</b>(벽시계 시점). 주기는 시각이
 * 흐르므로 "매일 06:10" 같은 것을 표현하지 못하고, cron 은 "5분마다"를 표현할 수는 있으나 확인이
 * 밀렸을 때의 따라잡기가 주기와 다르다. 그래서 하나로 합치지 않았다.
 *
 * <p><b>소스 하한은 두 표현 위에 똑같이 걸린다.</b> cron 을 1분으로 넣어도 하한이 5분이면 5분에 한
 * 번만 돈다 — 하한을 주기 쪽에만 걸면 cron 이 그 상한을 우회하는 구멍이 된다.
 */
public final class ReportRefreshSchedule {

    private ReportRefreshSchedule() {
    }

    /**
     * {@code now} 와 마지막 확인 시각은 서버 시계({@code serverZone}, 엔티티의 LocalDateTime 이 읽고 쓰이는 존)다.
     * cron 은 제품 존의 벽시계로 읽는다.
     *
     * @param floorSec             소스가 강제하는 최소 확인 간격
     * @param effectiveIntervalSec cron 이 없을 때 쓸 주기 (이미 하한으로 clamp 된 값)
     */
    public static boolean isDue(ReportRefreshPolicy policy, int floorSec,
                                int effectiveIntervalSec, LocalDateTime now, ZoneId serverZone) {
        LocalDateTime last = policy.getLastCheckedAt();
        // 막 켠 정책은 즉시 확인한다 — 첫 확인을 한 주기 미루면 "켰는데 아무 일도 안 일어난다"가 된다.
        // cron 도 같다: 다음 벽시계 시점까지 최대 한 달을 기다리게 두지 않는다.
        if (last == null) return true;
        // 하한보다 더 앞선 미래의 확인 시각은 확인 안 된 것으로 본다 — 확인 시각을 제품 존으로 적던 때의 행이라 서버 존과의
        // 차이만큼 앞서 있고, 그대로 두면 그만큼 멈춘다. 하한 안쪽의 미래는 instance 사이 시계 차이라 그대로 둔다 — 즉시
        // 돌리면 시계가 어긋난 instance 끼리 회차마다 두 번 돈다.
        if (last.isAfter(now.plusSeconds(Math.max(1, floorSec)))) return true;
        last = ProductZone.fromServerClock(last, serverZone);
        now = ProductZone.fromServerClock(now, serverZone);

        // 하한은 두 표현 공통의 바닥이다.
        if (now.isBefore(last.plusSeconds(Math.max(1, floorSec)))) return false;

        String cron = policy.getCron();
        if (cron != null && !cron.isBlank()) {
            LocalDateTime next = nextFire(cron, last);
            // 파싱 실패는 여기서 "안 돈다"로 끝낸다 — 잘못된 cron 을 주기로 대체해 돌리면 사용자가
            // 의도하지 않은 빈도로 돈다. 사유 표시는 정책 편집 시점의 검증이 맡는다.
            return next != null && !now.isBefore(next);
        }
        return !now.isBefore(last.plusSeconds(Math.max(1, effectiveIntervalSec)));
    }

    /** 파싱 실패 시 null. */
    public static LocalDateTime nextFire(String cron, LocalDateTime after) {
        try {
            return CronExpression.parse(cron).next(after);
        } catch (Exception e) {
            return null;
        }
    }

    public static boolean isValidCron(String cron) {
        if (cron == null || cron.isBlank()) return false;
        try {
            CronExpression.parse(cron);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    // ===================== 프리셋 ↔ cron =====================

    /**
     * 사용자가 고르는 벽시계 프리셋. 표면이 둘(콘솔 슬래시·보고서 화면)이라 조립과 되읽기를 여기
     * 한 곳에 둔다 — 갈리면 같은 프리셋이 표면마다 다른 시각에 돈다.
     */
    public enum PresetKind { DAILY, WEEKLY, MONTHLY }

    /** {@code dayOfWeek}·{@code dayOfMonth} 는 자기 종류에서만 의미가 있다(나머지는 null). */
    public record Preset(PresetKind kind, LocalTime at, DayOfWeek dayOfWeek, Integer dayOfMonth) {}

    public static String dailyCron(LocalTime at) {
        return String.format("0 %d %d * * *", at.getMinute(), at.getHour());
    }

    public static String weeklyCron(DayOfWeek dayOfWeek, LocalTime at) {
        return String.format("0 %d %d * * %s", at.getMinute(), at.getHour(),
                dayOfWeek.name().substring(0, 3));
    }

    public static String monthlyCron(int dayOfMonth, LocalTime at) {
        return String.format("0 %d %d %d * *", at.getMinute(), at.getHour(), dayOfMonth);
    }

    /**
     * cron 을 프리셋으로 되읽는다 — 화면이 {@code 0 10 6 * * *} 대신 "매일 06:10" 을 보이게 하려면
     * 저장된 것에서 그 뜻을 되찾아야 한다. 손으로 쓴 cron 은 프리셋 모양이 아닐 수 있으므로 null 을
     * 돌려주고, 그때 화면은 원시 cron 을 그대로 보인다.
     */
    public static Preset parsePreset(String cron) {
        if (cron == null || cron.isBlank()) return null;
        String[] f = cron.trim().split("\\s+");
        if (f.length != 6 || !"0".equals(f[0])) return null;
        Integer minute = literalInt(f[1]);
        Integer hour = literalInt(f[2]);
        if (minute == null || hour == null || !"*".equals(f[4])) return null;
        LocalTime at;
        try {
            at = LocalTime.of(hour, minute);
        } catch (Exception e) {
            return null;
        }
        boolean anyDayOfMonth = "*".equals(f[3]) || "?".equals(f[3]);
        boolean anyDayOfWeek = "*".equals(f[5]) || "?".equals(f[5]);
        if (anyDayOfMonth && anyDayOfWeek) return new Preset(PresetKind.DAILY, at, null, null);
        if (anyDayOfMonth) {
            DayOfWeek dow = dayOfWeek(f[5]);
            return dow == null ? null : new Preset(PresetKind.WEEKLY, at, dow, null);
        }
        if (!anyDayOfWeek) return null;
        Integer day = literalInt(f[3]);
        return (day == null || day < 1 || day > 31)
                ? null : new Preset(PresetKind.MONTHLY, at, null, day);
    }

    private static Integer literalInt(String field) {
        if (field == null || field.isEmpty()) return null;
        for (int i = 0; i < field.length(); i++) {
            if (!Character.isDigit(field.charAt(i))) return null;
        }
        try {
            return Integer.valueOf(field);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** cron 의 요일은 이름(MON)과 숫자(1) 둘 다 쓰인다 — 조립은 이름으로 하지만 되읽기는 둘 다 받는다. */
    private static DayOfWeek dayOfWeek(String field) {
        String v = field.toUpperCase(Locale.ROOT);
        for (DayOfWeek d : DayOfWeek.values()) {
            if (d.name().startsWith(v) || d.name().equals(v)) return d;
        }
        Integer n = literalInt(v);
        if (n == null) return null;
        // Spring cron: 0·7 = 일요일.
        if (n == 0 || n == 7) return DayOfWeek.SUNDAY;
        return (n >= 1 && n <= 6) ? DayOfWeek.of(n) : null;
    }
}
