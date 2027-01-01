package com.daquv.quvi.service.sql;

import java.util.Map;
import java.util.Objects;

/**
 * 후처리를 마쳐 고객 DB 로 나갈 수 있게 된 문장.
 *
 * <p><b>생성자가 package-private 이고 이 패키지의 게이트웨이 둘만 부른다</b>
 * ({@link SemanticSqlGateway} · {@link PhysicalSqlGateway}). {@link SqlExecutor} 의 실행 메서드가
 * {@code String} 이 아니라 이 타입을 받으므로, Agent을 안 탄 문장은 <b>실행에 넘길 방법이 없다</b> —
 * 규칙을 기억해서가 아니라 컴파일이 안 돼서 지켜진다.
 *
 * <p><b>함정</b>: {@code public} 생성자나 {@code of(String)} 같은 공개 팩토리를 달지 말 것. 그 순간
 * 이 타입은 감싸개일 뿐이고, 새 실행 경로는 다시 후처리를 고를 수 있게 된다.
 */
public final class ExecutableSql {

    private final String sql;
    /**
     * 게이트웨이(PROXY) 요청의 {@code params} — 문장과 한 몸이다. 문장에 암호화 토큰을 심은 판정이
     * 결과 복호화 목록도 정하므로, 따로 들고 다니면 둘이 다른 문장을 가리키게 된다. 없으면 null.
     */
    private final Map<String, Object> proxyParams;
    /**
     * {@link #wrapped} 로 감싸기 전의 문장, 감싸지 않았으면 null. Query Guard 는 감싸기 전 원문으로 판정하기도 해서(행 창·상한은
     * 원문의 비용을 바꾸지 않는다) 실행 증표의 대조가 이 사슬을 따라간다. 같음 판정에는 들지 않는다.
     */
    private final ExecutableSql origin;
    /**
     * Query Guard 가 이 문장의 pool 항목을 다른 요청자에게 최근접 안전 SQL 로 보일 때의 본문 — 권한 셰이핑 전이다. null 이면
     * 보이지 않는다(규칙 값이 든 문장). 같음 판정에는 들지 않는다.
     */
    private final String disclosableSql;
    // 사람·에이전트가 쓴 문장인가 — DB Source 의 결과 행 상한은 이 문장에만 건다. 시스템이 조립한 문장(미리보기·프로파일링·실측)은
    // 창 하나만 읽으려 나가므로, 그 결과 전체를 세면 큰 테이블의 미리보기가 상한까지 읽고 거절된다.
    private final boolean authored;

    ExecutableSql(String sql) {
        this(sql, null);
    }

    ExecutableSql(String sql, Map<String, Object> proxyParams) {
        this(sql, proxyParams, sql);
    }

    // 셰이핑본은 다른 요청자의 규칙과 권한 값을 담는다 — 셰이핑한 게이트웨이가 셰이핑 전 본문을 함께 넘긴다.
    ExecutableSql(String sql, Map<String, Object> proxyParams, String disclosableSql) {
        this(sql, proxyParams, disclosableSql, null, false);
    }

    /** 사람·에이전트가 쓴 문장 — {@link SemanticSqlGateway} 만 부른다. */
    static ExecutableSql authored(String sql, Map<String, Object> proxyParams, String disclosableSql) {
        return new ExecutableSql(sql, proxyParams, disclosableSql, null, true);
    }

    private ExecutableSql(String sql, Map<String, Object> proxyParams, String disclosableSql, ExecutableSql origin,
                          boolean authored) {
        if (sql == null || sql.isBlank()) {
            throw new IllegalArgumentException("실행할 SQL 이 비어 있습니다.");
        }
        this.sql = sql;
        this.proxyParams = proxyParams;
        this.disclosableSql = disclosableSql;
        this.origin = origin;
        this.authored = authored;
    }

    public String sql() {
        return sql;
    }

    public String disclosableSql() {
        return disclosableSql;
    }

    /** PROXY transport 만 읽는다 — JDBC·BigQuery 에는 받아 줄 상대가 없다. null 허용. */
    public Map<String, Object> proxyParams() {
        return proxyParams;
    }

    /**
     * 이 문장을 바깥 SELECT 로 <b>감싼</b> 새 실행문. 행 상한·필터·정렬처럼 문장을 고치지 않고
     * 덧씌우는 장식용이다 — 원문은 글자 그대로 안쪽 서브쿼리에 남으므로 후처리 결과가 훼손되지 않는다.
     *
     * <p>감싸기만 할 수 있다는 것이 요점이다. 치환이나 교체를 여는 연산을 여기 더하면 이 타입은
     * 감싸개일 뿐이 된다.
     *
     * <p>⚠️ 사용자의 {@code ORDER BY} 가 한 겹 내려간다 — 상한에 걸리면 "정렬 상위 N" 이 아닐 수 있다.
     */
    public ExecutableSql wrapped(String before, String after) {
        // 복호화 목록의 자리 번호는 결과 컬럼 순서라 바깥 SELECT * 가 덧씌워져도 그대로 맞는다.
        return new ExecutableSql(around(before, sql, after), proxyParams, disclosableWrapped(before, after), this,
                authored);
    }

    /**
     * {@link #wrapped} 와 같되 복호화 목록을 싣지 않는다. 바깥 SELECT 가 안쪽 컬럼의 값을 결과 셀로 내지 않을 때(집계·건수만
     * 내는 값 목록 등)만 쓴다 — 목록이 결과에 없는 컬럼을 가리키면 gateway 가 요청을 실패시킬 수 있다.
     *
     * <p>⚠️ 안쪽 컬럼 값이 한 셀이라도 그대로 흘러나오는 문장에 쓰면 암호문이 화면에 나간다.
     */
    public ExecutableSql wrappedWithoutDecrypt(String before, String after) {
        return new ExecutableSql(around(before, sql, after), null, disclosableWrapped(before, after), this, authored);
    }

    private String disclosableWrapped(String before, String after) {
        return disclosableSql == null ? null : around(before, disclosableSql, after);
    }

    private static String around(String before, String body, String after) {
        return (before == null ? "" : before) + body + (after == null ? "" : after);
    }

    boolean authored() {
        return authored;
    }

    /** 감싸기를 모두 거슬러 올라간 원문 — 감싸지 않았으면 자신. */
    ExecutableSql root() {
        ExecutableSql at = this;
        while (at.origin != null) {
            at = at.origin;
        }
        return at;
    }

    /** 이 문장이 {@code text} 그대로이거나, 감싸기를 거슬러 올라가 그 글자의 문장을 감싼 것인가. */
    public boolean isOrWraps(String text) {
        for (ExecutableSql at = this; at != null; at = at.origin) {
            if (at.sql.equals(text)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof ExecutableSql other && sql.equals(other.sql)
                && Objects.equals(proxyParams, other.proxyParams);
    }

    @Override
    public int hashCode() {
        return Objects.hash(sql, proxyParams);
    }

    @Override
    public String toString() {
        return sql;
    }
}
