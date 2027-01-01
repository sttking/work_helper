package com.daquv.quvi.service.document;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import com.daquv.quvi.sqlast.dialect.Dialect;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Purpose: boundary — quvi-data ↔ 고객 DB. 문서 문장을 감싼 열거·본문 질의가 <b>어느 상용 DBMS 에서도</b>
 * 파싱되고 같은 답을 낸다.
 *
 * <p>지키는 주장: 감싸기가 한 방언에서만 죽으면 그 배포에서는 원천이 하나도 서지 않거나 영원히 최신으로
 * 보인다 — 실패가 문장 상태로는 남지만, 등록 시험 실행이 같은 감싸기를 쓰므로 그 방언에서는 등록 자체가
 * 서지 않는다. 실제 서버 왕복이 아니면 검증되지 않는다.
 *
 * <p>보는 것: (1) 열거가 Document Key 마다 한 행과 행 수를 낸다, (2) 본문 질의가 순서 컬럼 순으로 행을 낸다,
 * (3) 내용이 그대로면 토큰도 그대로다, (4) 묶인 문서에서 행이 하나 지워지면 토큰이 움직인다.
 *
 * <p>실행: {@code script/integration-test.sh dialect}. 호스트가 비면 그 leg 는 SKIP.
 *
 * Rule: DOC-I3, DOC-I5
 */
@Tag("dialect")
class DocumentQueryWrapSeamIntegrationTest {

    private static final String DATABASE = "probedb";
    private static final String TABLE = "thread_message";
    private static final List<String> KEYS = List.of(DocumentQueryContract.KEY);

    /** 스레드 id 를 키로 낸 문장 — 스레드 1 은 키가 두 행으로 겹친다. */
    private static final String STATEMENT = "SELECT thread_id AS doc_key, seq AS doc_seq, author, text AS body,"
            + " updated_at FROM " + TABLE;

    record Leg(String name, String hostEnv, String defaultHost, int port, String url, String user,
               String password, String stampType, boolean clickhouse, boolean db2, String dialect) {
        @Override public String toString() {
            return name;
        }
    }

    static Stream<Leg> legs() {
        return Stream.of(
                new Leg("maria-11-4", "DIALECT_MARIA_HOST", "maria-11-4", 3306,
                        "jdbc:mysql://%s:%d/" + DATABASE, "probe", "probe_pw", "DATETIME", false, false, "mysql"),
                new Leg("clickhouse", "DIALECT_CLICKHOUSE_HOST", "clickhouse", 8123,
                        "jdbc:clickhouse://%s:%d/default", "probe", "probe_pw", "DateTime", true, false, "clickhouse"),
                new Leg("db2", "DIALECT_DB2_HOST", "db2", 50000,
                        "jdbc:db2://%s:%d/" + DATABASE, "db2inst1", "probe_pw", "TIMESTAMP", false, true, "db2"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("legs")
    @DisplayName("감싼 열거·본문·토큰 질의가 방언을 건너 파싱되고 같은 답을 낸다")
    void wrappedQueriesSurviveEveryDialect(Leg leg) throws Exception {
        String host = System.getenv().getOrDefault(leg.hostEnv(),
                System.getProperty(leg.hostEnv().toLowerCase().replace('_', '.'), leg.defaultHost()));
        assumeTrue(host != null && !host.isBlank(), leg.name() + " 호스트가 비어 있다 — 뺀 leg 다");

        try (Connection c = DriverManager.getConnection(
                String.format(leg.url(), host, leg.port()), leg.user(), leg.password());
             Statement s = c.createStatement()) {
            seed(leg, s);

            // 운영이 조립한 조각을 그대로 쓴다 — 테스트가 다시 조립하면 운영이 보내는 SQL 을 더 이상 보지 않는다.
            List<List<String>> enumerated = rows(s, DocumentQuerySql.enumerate(KEYS, true).around(STATEMENT), 2);
            assertThat(enumerated)
                    .as("열거가 죽으면 문장은 등록되지 않고, 선 문장의 원천도 늘지 않는다")
                    .extracting(row -> row.get(0) + ":" + row.get(1))
                    .containsExactly("1:2", "2:1");

            Dialect dialect = Dialect.of(leg.dialect());
            List<List<String>> body = rows(s, DocumentQuerySql.document(KEYS, List.of(2), dialect).around(STATEMENT), 5);
            assertThat(body).as("키로 짚은 행 하나만 나와야 그 행이 곧 문서다")
                    .extracting(row -> row.contains("other")).containsExactly(true);
            assertThat(rows(s, DocumentQuerySql.document(KEYS, List.of(1), dialect).around(STATEMENT), 5))
                    .as("키가 겹친 문서는 행이 둘로 나와 읽는 쪽이 가려낸다").hasSize(2);

            // 변경 토큰은 열거가 키마다 낸 (행 수, 갱신시각 최댓값) 이다.
            String enumeration = DocumentQuerySql.enumerate(KEYS, true).around(STATEMENT);
            String first = tokenOfThreadOne(s, enumeration);
            assertThat(tokenOfThreadOne(s, enumeration))
                    .as("내용이 그대로인데 토큰이 움직이면 매 점검이 전량 재읽기가 된다")
                    .isEqualTo(first);

            deleteOlderRow(leg, s);
            assertThat(tokenOfThreadOne(s, enumeration))
                    .as("행 삭제가 최댓값을 안 움직여도 토큰은 움직여야 한다")
                    .isNotEqualTo(first);
        }
    }

    private static void seed(Leg leg, Statement s) throws SQLException {
        drop(s, "DROP TABLE " + TABLE);
        String ddl = "CREATE TABLE " + TABLE + " (thread_id INTEGER, seq INTEGER, author VARCHAR(50),"
                + " text VARCHAR(200), updated_at " + leg.stampType() + ")";
        if (leg.clickhouse()) {
            ddl += " ENGINE = MergeTree ORDER BY tuple()";
        }
        s.execute(ddl);
        // 넣는 순서를 순서 컬럼과 어긋나게 둔다 — 삽입 순서에 기대는 읽기를 드러낸다.
        s.execute("INSERT INTO " + TABLE + " VALUES (1, 2, 'lee', 'msg-2', " + stamp(leg, "2026-01-02 00:00:00") + ")");
        s.execute("INSERT INTO " + TABLE + " VALUES (1, 1, 'kim', 'msg-1', " + stamp(leg, "2026-01-01 00:00:00") + ")");
        s.execute("INSERT INTO " + TABLE + " VALUES (2, 1, 'park', 'other', " + stamp(leg, "2026-01-03 00:00:00") + ")");
    }

    /** 스레드 1 의 오래된 메시지를 지운다 — 최댓값은 그대로다. */
    private static void deleteOlderRow(Leg leg, Statement s) throws SQLException {
        if (leg.clickhouse()) {
            s.execute("ALTER TABLE " + TABLE + " DELETE WHERE thread_id = 1 AND seq = 1 SETTINGS mutations_sync = 1");
            return;
        }
        s.execute("DELETE FROM " + TABLE + " WHERE thread_id = 1 AND seq = 1");
    }

    private static String stamp(Leg leg, String value) {
        return leg.db2() ? "TIMESTAMP('" + value + "')" : "'" + value + "'";
    }

    private static String tokenOfThreadOne(Statement s, String enumeration) throws SQLException {
        return rows(s, enumeration, 3).stream().filter(row -> "1".equals(row.get(0)))
                .map(row -> String.join("/", row)).findFirst().orElseThrow();
    }

    private static List<List<String>> rows(Statement s, String sql, int maxColumns) throws SQLException {
        List<List<String>> out = new ArrayList<>();
        try (ResultSet rs = s.executeQuery(sql)) {
            int columns = Math.min(maxColumns, rs.getMetaData().getColumnCount());
            while (rs.next()) {
                List<String> row = new ArrayList<>();
                for (int i = 1; i <= columns; i++) {
                    row.add(String.valueOf(rs.getObject(i)));
                }
                out.add(row);
            }
        }
        return out;
    }

    private static void drop(Statement s, String sql) {
        try {
            s.execute(sql);
        } catch (SQLException ignoredBecauseAbsent) {
            // 첫 실행이면 표가 없다.
        }
    }
}
