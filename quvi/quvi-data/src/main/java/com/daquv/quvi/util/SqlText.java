package com.daquv.quvi.util;

/**
 * 단일 SQL statement 텍스트 정규화 유틸.
 */
public final class SqlText {

    /**
     * 끝의 statement terminator(세미콜론)와 공백을 제거한다.
     *
     * <p>EXPLAIN PLAN ... FOR &lt;sql&gt; / EXPLAIN &lt;sql&gt; / JDBC {@code Statement.execute(sql)}는
     * 단일 statement만 받으며, 끝의 {@code ;}가 붙으면 Oracle은 ORA-00911(invalid character)로,
     * 일부 드라이버도 구문 오류로 거부한다. operator가 붙여넣은 SQL이 {@code ;}로 끝나는 흔한 케이스를
     * 막기 위한 보정 — 끝의 {@code ;}(연속 포함)와 그 주변 공백만 제거하고 본문은 건드리지 않는다.</p>
     *
     * @param sql 원본 SQL (null 가능)
     * @return 끝 {@code ;}/공백이 제거된 SQL. 입력이 null이면 null.
     */
    public static String stripStatementTerminator(String sql) {
        if (sql == null) {
            return null;
        }
        String t = sql.strip();
        while (t.endsWith(";")) {
            t = t.substring(0, t.length() - 1).strip();
        }
        return t;
    }

    private SqlText() {
    }
}
