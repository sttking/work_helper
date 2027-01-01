package com.daquv.quvi.dto.trace;

import java.math.BigInteger;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 요약이 보는 시간 창. 화면은 프리셋 셋을 버튼으로 내지만 값 자체는 임의다 — 운영 리듬은 배포마다
 * 다르고, "지금 몰리나(10분) · 방금 이상 있었나(1시간) · 오늘 누적(24시간)" 은 자주 쓰는 셋일 뿐
 * 가능한 전부가 아니다.
 *
 * <p>계약: <b>상대 창이다.</b> 절대 시각으로 굳히면 새로고침해도 창이 그때 그대로 멈추고, 공유한
 * 링크가 과거를 가리킨다. 목록 필터의 시작·끝 시각(절대)과 다른 축이라 한 값에 담지 않는다.
 *
 * <p>못 읽는 값은 <b>조용히 기본 창으로</b> 떨어진다 — 옛 링크의 죽은 값이나 오타 때문에 화면이
 * 비면, 운영자는 "조용한 10분" 과 "값이 틀렸다" 를 구별할 수 없다.
 */
public record TraceWindow(int minutes, String wire) {

    /** 화면이 버튼으로 내는 자주 쓰는 값. 이 셋만 허용한다는 뜻은 아니다. */
    public static final List<String> PRESETS = List.of("10m", "1h", "24h");

    /**
     * 창의 상한. 요약은 인덱스를 타는 건수 질의라 길어질수록 비싸지고, 그보다 긴 구간은 "지금
     * 무슨 일이 일어나나" 가 아니라 추세 질문이라 이 화면의 것이 아니다.
     */
    private static final int MAX_MINUTES = 30 * 24 * 60;

    // 자릿수를 묶지 않는다 — 형식이 맞는 큰 수는 못 읽는 값이 아니라 상한을 넘은 값이다.
    private static final Pattern FORMAT = Pattern.compile("^\\s*(\\d+)\\s*([mhd])\\s*$",
            Pattern.CASE_INSENSITIVE);

    public static final TraceWindow DEFAULT = new TraceWindow(10, "10m");

    public static TraceWindow of(String raw) {
        if (raw == null) {
            return DEFAULT;
        }
        Matcher matched = FORMAT.matcher(raw);
        if (!matched.matches()) {
            return DEFAULT;
        }
        String unit = matched.group(2).toLowerCase(Locale.ROOT);
        BigInteger minutes = new BigInteger(matched.group(1)).multiply(BigInteger.valueOf(minutesPerUnit(unit)));
        if (minutes.signum() == 0) {
            return DEFAULT;
        }
        // 상한을 넘으면 거절하지 않고 상한으로 깎되, 표기도 함께 깎는다 — 화면이 말하는 창과
        // 실제로 센 창이 다르면 그 숫자를 아무도 못 믿는다.
        if (minutes.compareTo(BigInteger.valueOf(MAX_MINUTES)) > 0) {
            return new TraceWindow(MAX_MINUTES, "30d");
        }
        return new TraceWindow(minutes.intValue(), matched.group(1) + unit);
    }

    private static int minutesPerUnit(String unit) {
        return switch (unit) {
            case "h" -> 60;
            case "d" -> 24 * 60;
            default -> 1;
        };
    }

    public LocalDateTime startFrom(LocalDateTime now) {
        return now.minusMinutes(minutes);
    }
}
