package com.daquv.quvi.service.sql;

import com.daquv.quvi.dto.query.ExecutionRewrite;
import com.daquv.quvi.util.PromptDates;
import com.daquv.quvi.util.DateExpressionEvaluator;
import lombok.extern.slf4j.Slf4j;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * gold SQL 안의 날짜 템플릿 변수를 실행 시점 값(Asia/Seoul)으로 치환한다.
 * <b>표현식 문법·치환 표의 정본은 spec 이다</b> — 여기 복제하지 말 것.
 *
 * <p><b>전제</b>: 토큰은 <b>문자열 리터럴 내부</b>에 둔다(예: {@code rch_st_dt <= '{{today - 30}}'}).
 * 그래야 저장 시점의 SQL 분석·카탈로그 검증이 정상 문자열로 파싱한다.
 *
 * <p><b>함정</b>: 평가 실패·미지원 토큰은 예외를 던지지 않고 <b>원본 {@code {{...}}} 를 그대로
 * 보존</b>한다(debug 로그만). gold SQL 을 망가뜨리지 않으려는 것이므로, 치환 안 된 토큰이 보이면
 * 버그가 아니라 미지원 표현식 신호로 읽어야 한다.
 *
 * <p>{@code today} 포맷·시간대는 NL2SQL 프롬프트({@link PromptDates#todayStr()})와 <b>같아야 한다</b>
 * — 어긋나면 gold 와 agent 가 다른 "오늘"을 봐서 false-fail 이 난다.
 *
 * <p>단일 브레이스 {@code {today}}/{@code {today_dash}} 는 legacy alias 로 계속 동작한다.
 */
@Slf4j
public final class GoldSqlTemplateResolver {

    private static final Pattern EXPR_TOKEN = Pattern.compile("\\{\\{(.+?)}}");
    private static final Pattern LEGACY_TODAY_DASH = Pattern.compile("(?<!\\{)\\{today_dash}(?!})");
    private static final Pattern LEGACY_TODAY = Pattern.compile("(?<!\\{)\\{today}(?!})");

    private static final DateTimeFormatter YYYYMMDD = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final DateTimeFormatter YYYY_MM_DD = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    private GoldSqlTemplateResolver() {
    }

    /**
     * 치환본 + 그 내역. {@code rewrites} 의 {@code from} 은 <b>입력 SQL 에 등장한 토큰 원문</b>
     * 이므로, 등록 원문을 그대로 띄우는 화면이 그 자리에 hover 를 붙일 수 있다. 평가 실패로 보존된
     * 토큰은 담지 않는다(치환이 일어나지 않았으므로).
     */
    public record Resolved(String sql, List<ExecutionRewrite> rewrites) {
    }

    /** 주입형 — 주어진 날짜로 치환(단위 테스트용, 결정적). */
    public static String resolve(String sql, LocalDate today) {
        return resolveWithTrace(sql, today).sql();
    }

    public static Resolved resolveWithTrace(String sql) {
        return resolveWithTrace(sql, LocalDate.now(PromptDates.zone()));
    }

    public static Resolved resolveWithTrace(String sql, LocalDate today) {
        if (sql == null || sql.isBlank() || today == null) {
            return new Resolved(sql, List.of());
        }
        // 같은 토큰이 여러 번 나오면 한 번만 담는다 — 소비자는 from 의 모든 등장 자리에 붙인다.
        Map<String, ExecutionRewrite> traced = new LinkedHashMap<>();
        // 1) {{ expr }} 표현식 엔진
        Matcher m = EXPR_TOKEN.matcher(sql);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String value = tryEval(m.group(1).trim(), today);
            if (value != null) {
                traced.putIfAbsent(m.group(), ExecutionRewrite.date(m.group(), value));
            }
            m.appendReplacement(sb, Matcher.quoteReplacement(value != null ? value : m.group()));
        }
        m.appendTail(sb);
        // 2) legacy 단일 브레이스 토큰 (backward-compat). {{...}} 잔존물과 충돌 없게 lookaround.
        String out = sb.toString();
        out = traceReplaceAll(LEGACY_TODAY_DASH, out, today.format(YYYY_MM_DD), "{today_dash}", traced);
        out = traceReplaceAll(LEGACY_TODAY, out, today.format(YYYYMMDD), "{today}", traced);
        return new Resolved(out, List.copyOf(traced.values()));
    }

    /** legacy 토큰 치환 + (한 번이라도 걸렸으면) 내역 기록. */
    private static String traceReplaceAll(Pattern pattern, String sql, String value, String token,
            Map<String, ExecutionRewrite> traced) {
        Matcher m = pattern.matcher(sql);
        if (!m.find()) {
            return sql;
        }
        traced.putIfAbsent(token, ExecutionRewrite.date(token, value));
        return m.reset().replaceAll(Matcher.quoteReplacement(value));
    }

    /** 표현식 1개 평가 — 실패 시 null(호출부에서 원본 토큰 보존). */
    private static String tryEval(String expr, LocalDate today) {
        try {
            return DateExpressionEvaluator.evalToken(expr, today);
        } catch (RuntimeException e) {
            log.debug("gold SQL 날짜 표현식 평가 실패, 원본 보존: '{}' ({})", expr, e.getMessage());
            return null;
        }
    }
}
