package com.daquv.quvi.service.sl.expr;

import java.util.regex.Pattern;

/**
 * SL 이 저장한 SQL 조각(join expr · expression body)을 분석기에 넘길 온전한 문장으로 감싼다.
 *
 * <p><b>계약</b>: 조각에 소스가 없으면 FROM 자리에
 * {@link JoinExprAnalyzer#WRAPPER_DUMMY_TABLE} 을 채워 넣는다 — 파싱을 위한 자리표시자라
 * references 에서 걸러져야 한다({@link ExprReferences#from} 이 한다). 새 호출자를 만들 때
 * 그 필터를 건너뛰면 없는 테이블이 카탈로그 검증에 올라간다.
 *
 * <p><b>why</b>: 조각은 한 관형으로 저장되지 않는다. 같은 join 자리에
 * {@code INNER JOIN b ON …} · {@code FROM a INNER JOIN b ON …} · 술어만({@code a.x = b.y}) 이
 * 섞여 있고, expression body 에도 {@code WHERE …} · {@code FROM …} · JOIN 절이 섞여 있다.
 * 관형 하나만 가정하고 감싸면 나머지는 통째로 파싱 실패해 화면에 "참조 없음" 으로 보인다.
 *
 * <p><b>함정</b>: 관형을 못 알아본 조각의 처분이 join 과 expression 에서 다르다 — join 은 술어,
 * expression 은 projection 으로 본다. 둘을 한 fallback 으로 합치면 한쪽이 반드시 깨진다.
 */
public final class SlExprWrapper {

    private static final String DUMMY = JoinExprAnalyzer.WRAPPER_DUMMY_TABLE;
    // 새 줄에서 시작한다 — 같은 줄이면 조각 끝의 줄 주석(MySQL·BigQuery 의 # 포함)이 FROM 을 삼켜
    // `DELETE FROM t; #` 가 컬럼 DELETE 를 읽는 SELECT 한 문장이 된다.
    private static final String DUMMY_FROM = "\nFROM " + DUMMY;

    private static final Pattern FULL_QUERY =
            Pattern.compile("^\\s*(select|with)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern HAS_FROM =
            Pattern.compile("\\bfrom\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern FROM_FRAGMENT =
            Pattern.compile("^\\s*from\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern WHERE_FRAGMENT =
            Pattern.compile("^\\s*where\\b", Pattern.CASE_INSENSITIVE);
    // 파서가 받는 join 머리와 같은 벌 — JOIN · [CROSS|NATURAL|INNER|LEFT|RIGHT|FULL] [OUTER] JOIN.
    private static final Pattern JOIN_FRAGMENT = Pattern.compile(
            "^\\s*((cross|natural|inner|left|right|full)\\s+)?(outer\\s+)?join\\b",
            Pattern.CASE_INSENSITIVE);

    private SlExprWrapper() {
    }

    /** 관형을 못 알아본 조각을 projection 으로 본다 ({@code SUM(x)} · {@code CASE …}). */
    public static String wrapExpression(String expr) {
        return wrap(expr, false).sql();
    }

    /** 관형을 못 알아본 조각을 join 술어로 본다 ({@code a.x = b.y}). */
    public static String wrapJoin(String expr) {
        return wrap(expr, true).sql();
    }

    /** {@link #wrapExpression} 과 같고, 감싼 문장 안에서 조각이 놓인 자리를 함께 준다. */
    public static Wrapped wrapExpressionWithSpan(String expr) {
        return wrap(expr, false);
    }

    /** {@link #wrapJoin} 과 같고, 감싼 문장 안에서 조각이 놓인 자리를 함께 준다. */
    public static Wrapped wrapJoinWithSpan(String expr) {
        return wrap(expr, true);
    }

    /**
     * 감싼 문장과, 그 안에서 조각(앞뒤 공백을 뺀 원문)이 차지한 {@code [bodyStart, bodyEnd)}.
     * 감싼 부분은 이 구간 밖에만 있다 — 원문을 고쳐 돌려줄 호출자는 이 구간 안만 고친다.
     */
    public record Wrapped(String sql, int bodyStart, int bodyEnd) {
    }

    private static Wrapped wrap(String expr, boolean predicateFallback) {
        if (expr == null || expr.isBlank()) {
            String sql = "SELECT null FROM " + DUMMY;
            return new Wrapped(sql, sql.length(), sql.length());
        }
        String body = expr.trim();
        // 형태 판별은 주석을 뗀 글로 한다 — 설명 주석이 앞에 붙은 조각도 같은 형태로 읽혀야 한다.
        // 감싸는 것은 주석이 든 원문이다(고쳐 쓰는 쪽이 구간 위치로 원문을 편집한다).
        String shape = ExprComments.strip(body);

        if (FULL_QUERY.matcher(shape).find()) {
            // FROM 이 없으면 physical source 가 없어 분석이 컬럼을 죄다 버린다 — references 가
            // 비면 scope resolver 는 "근거 없음" 으로 읽어 걸러야 할 것을 통과시킨다.
            return HAS_FROM.matcher(shape).find()
                    ? around("", body, "")
                    : around("", body, DUMMY_FROM);
        }
        if (FROM_FRAGMENT.matcher(shape).find()) {
            // 조각이 자기 소스를 들고 있다 — dummy 를 끼우면 FROM 이 둘이 되어 문장이 깨진다.
            return around("SELECT 1 ", body, "");
        }
        if (JOIN_FRAGMENT.matcher(shape).find() || WHERE_FRAGMENT.matcher(shape).find()) {
            return around("SELECT 1 FROM " + DUMMY + " ", body, "");
        }
        return predicateFallback
                ? around("SELECT 1 FROM " + DUMMY + " WHERE ", body, "")
                : around("SELECT ", body, DUMMY_FROM);
    }

    private static Wrapped around(String prefix, String body, String suffix) {
        return new Wrapped(prefix + body + suffix, prefix.length(), prefix.length() + body.length());
    }
}
