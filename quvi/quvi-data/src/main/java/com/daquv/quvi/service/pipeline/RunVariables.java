package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.sqlast.dialect.Dialect;

import com.daquv.quvi.dto.pipeline.PipelineDefinition;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 실행 변수 — {@code ${date:PATTERN}}·{@code ${date:PATTERN:-1}}(실행 날짜에서 며칠 앞뒤), 기간의 처음과 끝
 * {@code ${start:PATTERN}}·{@code ${end:PATTERN}}, key 범위 조각의 {@code ${keyFrom}}·{@code ${keyTo}}, 값 조각의
 * {@code ${value}}(이름 있는 값은 {@code ${value.이름}}), Stream 의 {@code ${cursor}}. 정의 안에서 실행이 채우는 값은 이것뿐이다(DP-I1). {@code cursor} 는 주소·inline 문장에 적는 글,
 * {@code cursorBound} 는 bind 에 싣는 값이다({@link PipelineCursorStore#carry}).
 */
public record RunVariables(LocalDate runDate, String cursor, Object cursorBound, LocalDate periodStart,
                           LocalDate periodEnd, String keyFrom, String keyTo, String value, Map<String, String> named) {

    private static final Pattern VAR = Pattern.compile(
            "\\$\\{((date|start|end):([^}:]+)(?::([+-]?\\d+))?|cursor|keyFrom|keyTo|(value)(?:\\.([A-Za-z_][A-Za-z0-9_]*))?)}");

    public RunVariables(LocalDate runDate, String cursor, Object cursorBound, LocalDate periodStart, LocalDate periodEnd,
                        String keyFrom, String keyTo, String value) {
        this(runDate, cursor, cursorBound, periodStart, periodEnd, keyFrom, keyTo, value, Map.of());
    }

    /** 기간은 실행 날짜 하루다. cursor 는 글로 싣는다. */
    public RunVariables(LocalDate runDate, String cursor) {
        this(runDate, cursor, cursor, runDate, runDate, null, null, null, Map.of());
    }

    public RunVariables withPeriod(LocalDate start, LocalDate end) {
        return new RunVariables(runDate, cursor, cursorBound, start, end, keyFrom, keyTo, value, named);
    }

    public RunVariables withKeyRange(String from, String to) {
        return new RunVariables(runDate, cursor, cursorBound, periodStart, periodEnd, from, to, value, named);
    }

    public RunVariables withValue(String v) {
        return new RunVariables(runDate, cursor, cursorBound, periodStart, periodEnd, keyFrom, keyTo, v, named);
    }

    /** @param ref {@code value} 나 {@code value.이름} — 앞 조각이 둔 다른 값은 그대로 둔다 */
    public RunVariables withValue(String ref, String v) {
        if (PipelineDefinition.VALUE_REF.equals(ref)) return withValue(v);
        Map<String, String> next = new HashMap<>(named);
        next.put(ref.toLowerCase(Locale.ROOT), v);
        return new RunVariables(runDate, cursor, cursorBound, periodStart, periodEnd, keyFrom, keyTo, value,
                Map.copyOf(next));
    }

    /** 이 조각의 값 변수 모두 — 이름 없는 값은 {@code value}, 이름 있는 것은 {@code value.이름}. 값 조각이 아니면 비었다. */
    public Map<String, String> values() {
        Map<String, String> out = new HashMap<>(named);
        if (value != null) out.put(PipelineDefinition.VALUE_REF, value);
        return out;
    }

    public RunVariables withValues(Map<String, String> refs) {
        RunVariables out = this;
        for (Map.Entry<String, String> e : refs.entrySet()) out = out.withValue(e.getKey(), e.getValue());
        return out;
    }

    public RunVariables withCursor(String text, Object bound) {
        return new RunVariables(runDate, text, bound, periodStart, periodEnd, keyFrom, keyTo, value, named);
    }

    /** 변수를 값으로 바꾼 글. 모르는 {@code ${…}} 는 그대로 둔다. 빈 cursor 는 빈 글이다. */
    public String fill(String text) {
        return text == null ? null : replace(text, v -> v);
    }

    /** 값 조각의 적은 값용 — 날짜·기간 변수만 채우고 나머지 {@code ${…}} 는 그대로 둔다. */
    public String fillDates(String text) {
        StringBuilder out = new StringBuilder();
        Matcher m = VAR.matcher(text);
        while (m.find()) {
            m.appendReplacement(out, Matcher.quoteReplacement(m.group(2) == null ? m.group() : valueOf(m)));
        }
        m.appendTail(out);
        return out.toString();
    }

    /**
     * 주소용 {@link #fill} — {@code ${value}} 만 경로 한 토막으로 encode 한다. 값 목록은 정의에 적힌 글이라 {@code /}·{@code ?} 가 들면
     * 경로를 바꾼다. 날짜는 형식에 {@code /} 를 일부러 넣어 경로를 짓기도 하므로 그대로 둔다.
     */
    public String fillUrl(String text) {
        if (text == null) return null;
        StringBuilder out = new StringBuilder();
        Matcher m = VAR.matcher(text);
        while (m.find()) {
            String v = valueOf(m);
            if (m.group(5) != null) v = URLEncoder.encode(v, StandardCharsets.UTF_8).replace("+", "%20");
            m.appendReplacement(out, Matcher.quoteReplacement(v));
        }
        m.appendTail(out);
        return out.toString();
    }

    /**
     * DB 원천의 문장용 — 변수 자리를 {@code ?} 로 바꾸고 값을 차례로 {@code params} 에 담는다. cursor 는 대상의 데이터에서 온 값이라
     * bind 를 실을 수 있는 곳에서는 문장에 글로 넣지 않는다. cursor 는 칸 type 의 값으로, 나머지는 글로 싣는다.
     *
     * @throws IllegalArgumentException 문장에 {@code ${cursor}} 가 있는데 cursor 가 비었을 때
     */
    public String bind(String sql, List<Object> params) {
        StringBuilder out = new StringBuilder();
        Matcher m = VAR.matcher(sql);
        while (m.find()) {
            if ("cursor".equals(m.group(1))) {
                requireCursor();
                params.add(cursorBound != null ? cursorBound : cursor);
            } else {
                params.add(valueOf(m));
            }
            m.appendReplacement(out, "?");
        }
        m.appendTail(out);
        return out.toString();
    }

    /**
     * bind 를 실을 자리가 없는 DB 원천(PROXY·Salesforce)의 문장용 — 변수 자리를 {@code dialect} 의 문자열 literal 로 적는다. 값은
     * {@link #bind} 가 싣는 글과 같다.
     *
     * @throws IllegalArgumentException literal 밖으로 샐 수 있는 글자(역슬래시·제어문자)가 든 값 — 변수를 빼고 보내지 않는다.
     *                                  문장에 {@code ${cursor}} 가 있는데 cursor 가 비었을 때
     */
    public String inline(String sql, Dialect dialect) {
        if (names(sql).contains("cursor")) requireCursor();
        return replace(sql, value -> {
            String literal = dialect.untrustedStringLiteral(value);
            if (literal == null) {
                throw new IllegalArgumentException("실행 변수의 값에 SQL 로 안전하게 적을 수 없는 글자(역슬래시·제어문자)가 있습니다.");
            }
            return literal;
        });
    }

    // 빈 cursor 를 '' 로 보내면 Oracle 은 NULL 로 읽어 `> NULL` 이 첫 실행부터 늘 0 행이고, NULL 로 보내도 같다. 대상이 비어
    // cursor 가 다시 비므로 다음 실행도 0 행이다 — 조용히 성공하지 않고 처음 값을 정하게 한다.
    private void requireCursor() {
        if (cursor == null) {
            throw new IllegalArgumentException("${cursor} 에 넣을 값이 없습니다 — 저장된 cursor 도, 대상 테이블의 값도 없습니다. "
                    + "Stream 의 cursor 처음 값을 정하세요.");
        }
    }

    public static void check(String text) {
        if (text == null) return;
        Matcher m = VAR.matcher(text);
        while (m.find()) {
            if (m.group(3) != null) {
                try {
                    DateTimeFormatter.ofPattern(m.group(3));
                } catch (IllegalArgumentException e) {
                    throw new IllegalArgumentException("날짜 변수의 형식이 올바르지 않습니다: " + m.group(3));
                }
            }
        }
    }

    private String replace(String text, UnaryOperator<String> escape) {
        StringBuilder out = new StringBuilder();
        Matcher m = VAR.matcher(text);
        while (m.find()) {
            m.appendReplacement(out, Matcher.quoteReplacement(escape.apply(valueOf(m))));
        }
        m.appendTail(out);
        return out.toString();
    }

    private String valueOf(Matcher m) {
        String name = m.group(1);
        if ("cursor".equals(name)) {
            return cursor == null ? "" : cursor;
        }
        if ("keyFrom".equals(name)) return keyFrom == null ? "" : keyFrom;
        if ("keyTo".equals(name)) return keyTo == null ? "" : keyTo;
        if (m.group(5) != null) {
            // named 의 열쇠는 withValue 가 둔 그대로 "value.이름" 이다 — 이름만으로 찾으면 언제나 비어, 주소와 문장에 빈 글이 들어간다.
            String v = m.group(6) == null ? value
                    : named.get(PipelineDefinition.VALUE_REF + "." + m.group(6).toLowerCase(Locale.ROOT));
            return v == null ? "" : v;
        }
        LocalDate base = switch (m.group(2)) {
            case "start" -> periodStart == null ? runDate : periodStart;
            case "end" -> periodEnd == null ? runDate : periodEnd;
            default -> runDate;
        };
        int offset = m.group(4) == null ? 0 : Integer.parseInt(m.group(4));
        return base.plusDays(offset).format(DateTimeFormatter.ofPattern(m.group(3)));
    }

    /** 글이 놓은 값 변수들 — {@code value} 나 {@code value.이름}(이름은 소문자). */
    static List<String> valueRefs(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) return out;
        Matcher m = VAR.matcher(text);
        while (m.find()) {
            if (m.group(5) != null) {
                out.add(m.group(6) == null ? m.group(5) : m.group(5) + "." + m.group(6).toLowerCase(Locale.ROOT));
            }
        }
        return out;
    }

    static List<String> names(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) return out;
        Matcher m = VAR.matcher(text);
        while (m.find()) out.add(m.group(2) != null ? m.group(2) : m.group(5) != null ? m.group(5) : m.group(1));
        return out;
    }
}
