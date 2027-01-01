package com.daquv.quvi.service.document;

import java.math.BigDecimal;
import java.util.List;

import com.daquv.quvi.sqlast.dialect.Dialect;

/**
 * Document Query 를 감싸는 바깥 SELECT 조각들. 문장은 언제나 파생 테이블 안에 글자 그대로 남는다 — 고치지 않고
 * 덧씌우기만 한다. 감싼 전체가 관문의 암호화 표시를 지난다: 바깥 SELECT 와 키 조건이 실제로 나가는 문장이다.
 *
 * <p><b>바깥에서 출력 컬럼을 인용하지 않는다.</b> 인용하지 않은 별칭은 방언이 접는 방향(대문자·소문자)
 * 으로 접히고, 인용하지 않은 참조도 같은 방향으로 접혀 만난다. 인용하면 Oracle 에서
 * {@code "doc_key"} 가 {@code DOC_KEY} 를 못 찾는다.
 *
 * <p><b>키 값은 리터럴로 끼운다 — bind 파라미터를 쓰지 않는다.</b> 프록시 연결은 문장만 보내고 바인딩
 * 값을 싣지 않는다. 한쪽만 파라미터를 쓰면 같은 좌표가 연결 종류에 따라 다르게 동작한다.
 *
 * <p>방언 왕복 테스트가 이 메서드들을 부른다 — 테스트가 문장을 다시 조립하면 운영이 보내는 SQL 을 더
 * 이상 보지 않는다.
 */
public final class DocumentQuerySql {

    static final String ALIAS = "quvi_doc_q";
    public static final String TOKEN_MAX = "quvi_u";
    public static final String ROW_COUNT = "quvi_n";

    // 줄바꿈은 문장이 줄 주석(-- ...)으로 끝나도 닫는 괄호가 먹히지 않게 하려고 넣는다.
    private static final String OPEN = " FROM (\n";
    private static final String CLOSE = "\n) " + ALIAS;

    private DocumentQuerySql() {
    }

    /** 감싸기 한 벌 — {@code before + 문장 + after}. */
    public record Wrap(String before, String after) {

        public String around(String sql) {
            return before + sql + after;
        }
    }

    /** 결과 컬럼 이름만 보는 읽기 — 계약 판정이 쓴다. 행 수는 호출자의 상한이 끊는다. */
    public static Wrap columns() {
        return new Wrap("SELECT *" + OPEN, CLOSE);
    }

    /**
     * Document Key 열거 — 키마다 행 수와(있으면) 갱신시각 최댓값. 본문을 싣지 않는다: 산문은 행 하나가
     * 킬로바이트 단위라 열거가 본문을 들면 문장 전체를 읽는 일이 된다.
     *
     * <p>정렬은 키로 한다 — 본문은 대개 LOB 이고 LOB 정렬을 거부하는 방언이 있다.
     */
    public static Wrap enumerate(List<String> keyColumns, boolean hasUpdatedAt) {
        String keys = String.join(", ", keyColumns);
        return new Wrap("SELECT " + keys + ", COUNT(*) AS " + ROW_COUNT
                + (hasUpdatedAt ? ", MAX(" + DocumentQueryContract.UPDATED_AT + ") AS " + TOKEN_MAX : "")
                + OPEN,
                CLOSE + " GROUP BY " + keys + " ORDER BY " + keys);
    }

    /**
     * 문서 하나의 행 — 둘 이상이면 키가 유일하지 않은 것이라 호출자가 둘째 행까지 읽어 가린다.
     *
     * @param dialect 문장을 실행할 DB Source 의 방언 — 키 값을 그 방언의 문자열 규칙으로 적는다
     * @throws DocumentReadFailure 키 값을 그 방언에서 리터럴 밖으로 새지 않게 적을 수 없을 때
     */
    public static Wrap document(List<String> keyColumns, List<Object> values, Dialect dialect)
            throws DocumentReadFailure {
        return new Wrap("SELECT *" + OPEN, CLOSE + where(keyColumns, values, dialect));
    }

    private static String where(List<String> keyColumns, List<Object> values, Dialect dialect)
            throws DocumentReadFailure {
        if (keyColumns.size() != values.size()) {
            throw new IllegalArgumentException("Document Key 컬럼 수(" + keyColumns.size()
                    + ")와 값 수(" + values.size() + ")가 다릅니다.");
        }
        StringBuilder where = new StringBuilder(" WHERE ");
        for (int i = 0; i < keyColumns.size(); i++) {
            if (i > 0) {
                where.append(" AND ");
            }
            where.append(keyColumns.get(i)).append(" = ").append(literal(keyColumns.get(i), values.get(i), dialect));
        }
        return where.toString();
    }

    // 키 값은 열거가 고객 DB 에서 읽어 온 데이터다. 관문의 읽기 전용 판정은 안쪽 문장만 보고 이 바깥 조각은 보지
    // 않으므로, 적는 자리에서 막지 못하면 아무도 막지 않는다 — 홑따옴표만 겹치면 MySQL 에서는 \' 로 닫힘이 풀리고
    // BigQuery 에서는 '' 가 문법 오류다. 적을 수 없는 값은 조건을 빼지 않고 읽기를 거부한다(fail-closed).
    private static String literal(String column, Object value, Dialect dialect) throws DocumentReadFailure {
        if (value instanceof BigDecimal decimal) {
            return decimal.toPlainString();   // toString 은 1E+3 같은 지수 표기를 낸다
        }
        if (value instanceof Number number) {
            return number.toString();
        }
        String literal = dialect.untrustedStringLiteral(String.valueOf(value));
        if (literal == null) {
            throw new DocumentReadFailure(DocumentReadFailure.Kind.STATEMENT, "Document Key '" + column
                    + "' 의 값에 이 DB Source 의 SQL 로 안전하게 적을 수 없는 글자(역슬래시·제어문자)가 있어 이 Document 를"
                    + " 읽지 않습니다.");
        }
        return literal;
    }
}
