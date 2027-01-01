package com.daquv.quvi.service.sql;

import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.dialect.Dialect;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Purpose: boundary — quvi-data 의 {@code db2} 방언 ↔ 실제 Db2 (LUW) 서버.
 *
 * <p>MariaDB leg 와 묻는 것이 다르다. Db2 는 운영 경로가 PROXY 뿐이라(드라이버 미번들) 재현할 연결
 * 설정이 없다. 여기서 묻는 것은 <b>우리가 되쓴 SQL 이 그 서버에서 실제로 도는가</b>다 — 방언을 세울 때
 * 문법 왕복은 유닛이 잠갔지만, 재생성본이 문법적으로 맞는 Db2 인지는 서버만 안다. 그 위에 카탈로그
 * ({@code SYSCAT}, INFORMATION_SCHEMA 가 없다)와 드라이버가 보고하는 타입명을 실측해 둔다.
 *
 * <p><b>LUW 의 초록이 z/OS·IBM i 의 초록은 아니다.</b> 세 계열은 같은 토큰으로 붙되 이 leg 는 LUW 만 본다.
 *
 * <p>실행: {@code script/integration-test.sh dialect}. 컨테이너가 privileged 를 요구하므로 막힌 러너는
 * {@code DIALECT_SKIP_DB2=1} — 그러면 호스트가 비어 이 클래스는 SKIP 된다.
 */
@Tag("dialect")
class Db2SeamIntegrationTest {

    private static final String DATABASE = "probedb";
    private static final String USER = "db2inst1";
    private static final String PASSWORD = "probe_pw";

    /** Db2 가 문법 오류로 분류하는 SQLSTATE. 그 밖의 42xxx 는 이름·타입 문제라 장난감 스키마 탓일 수 있다. */
    private static final Set<String> SYNTAX_SQLSTATES = Set.of("42601", "42602", "42604");

    /**
     * 코퍼스 31 줄 중 이 수 이상은 <b>실행까지</b> 돼야 한다. 문법 오류 0 만 보면 "서버가 아무것도 안 받았다"
     * 와 구별이 안 된다. 나머지는 장난감 스키마의 타입 문제(정수에 MONTHS_BETWEEN 등)로 남는다.
     */
    private static final int EXECUTED_FLOOR = 24;

    private static String host;

    @BeforeAll
    static void requireServer() {
        host = System.getenv().getOrDefault("DIALECT_DB2_HOST", System.getProperty("dialect.db2.host", "db2"));
        assumeTrue(host != null && !host.isBlank(), "Db2 호스트가 비어 있다 — DIALECT_SKIP_DB2 로 뺀 leg 다");
    }

    private static Connection connect() throws SQLException {
        // 운영 풀이 조립할 URL 은 아직 없다(드라이버 미번들). jcc 의 기본 형태를 그대로 쓴다.
        return DriverManager.getConnection("jdbc:db2://" + host + ":50000/" + DATABASE, USER, PASSWORD);
    }

    @Test
    @DisplayName("db2 방언이 되쓴 코퍼스가 Db2 에서 실제로 돈다 — 문법 오류 0, 대부분은 실행까지")
    void regeneratedCorpusRunsOnDb2() throws Exception {
        Dialect db2 = Dialect.of(DbType.DB2.toDialect());
        try (Connection c = connect(); Statement s = c.createStatement()) {
            assertThat(c.getMetaData().getDatabaseProductName())
                    .as("Db2 가 아닌 서버에 붙었다 — compose 대상이 바뀌었는지 확인")
                    .containsIgnoringCase("DB2");
            seed(s);

            Map<String, String> syntaxFailures = new LinkedHashMap<>();
            Map<String, String> semanticFailures = new LinkedHashMap<>();
            int executed = 0;
            for (String sql : corpus()) {
                // 원문이 아니라 <b>재생성본</b>을 보낸다 — 재작성 경로가 내보내는 것이 그것이다.
                String regenerated = SqlAst.parseOne(sql, db2).sql(db2);
                try (ResultSet rs = s.executeQuery(regenerated)) {
                    while (rs.next()) {
                        // 끝까지 읽는다 — 커서를 열어 둔 채 다음 문장으로 가면 잠금 힌트 줄이 서로를 막는다.
                    }
                    executed++;
                } catch (SQLException e) {
                    String state = e.getSQLState() == null ? "" : e.getSQLState();
                    (SYNTAX_SQLSTATES.contains(state) ? syntaxFailures : semanticFailures)
                            .put(regenerated, state + " " + e.getMessage());
                }
            }
            semanticFailures.forEach((sql, why) ->
                    System.out.println("[db2-it] 실행 안 됨(문법 아님): " + sql + "\n    " + why));

            assertThat(syntaxFailures)
                    .as("재생성본을 Db2 가 문법 오류로 거절했다 — 파서가 아니라 생성기가 틀린 자리다")
                    .isEmpty();
            assertThat(executed)
                    .as("실행까지 된 줄이 너무 적다 — 스키마가 코퍼스와 어긋났거나 서버가 다른 것이다")
                    .isGreaterThanOrEqualTo(EXECUTED_FLOOR);
        }
    }

    /** INFORMATION_SCHEMA 가 없다 — introspection 전략을 세울 때 여기서 확인한 컬럼명이 그 재료다. */
    @Test
    @DisplayName("카탈로그는 SYSCAT 이다 — 표·컬럼·코멘트가 거기서 나온다")
    void catalogIsSyscat() throws Exception {
        try (Connection c = connect(); Statement s = c.createStatement()) {
            seed(s);

            List<String> tables = new ArrayList<>();
            try (ResultSet rs = s.executeQuery(
                    "SELECT TABNAME FROM SYSCAT.TABLES WHERE TABSCHEMA = CURRENT SCHEMA AND TYPE = 'T'")) {
                while (rs.next()) tables.add(rs.getString(1));
            }
            assertThat(tables).contains("T", "T1", "T2");

            List<String> columns = new ArrayList<>();
            String remark = null;
            try (ResultSet rs = s.executeQuery(
                    "SELECT COLNAME, TYPENAME, LENGTH, SCALE, NULLS, COLNO, REMARKS FROM SYSCAT.COLUMNS"
                            + " WHERE TABSCHEMA = CURRENT SCHEMA AND TABNAME = 'T' ORDER BY COLNO")) {
                while (rs.next()) {
                    columns.add(rs.getString("COLNAME"));
                    if ("NM".equals(rs.getString("COLNAME"))) {
                        remark = rs.getString("REMARKS");
                    }
                }
            }
            // 인용 없이 만든 이름은 대문자로 접힌다 — "MixedCase" 만 원문 그대로다. 이 대소문자 규칙이
            // Db2 방언의 unquotedFolding=UPPER 와 같아야 스코프 해소가 카탈로그와 맞는다.
            assertThat(columns).containsExactly("ID", "NM", "A", "B", "DT", "DEPT", "SAL", "AMT", "MixedCase");
            assertThat(remark).isEqualTo("name of row");
        }
    }

    /**
     * 벤더 문서로 옮겨 적은 타입 표를 드라이버가 실제로 보고하는 이름과 맞춰 본다. 표는 드라이버 jar 가
     * 배포물에 들어올 때 리플렉션 추출본으로 바뀌지만, 그 전까지는 이 실측이 표의 유일한 검증이다.
     */
    @Test
    @DisplayName("드라이버가 보고하는 타입명이 벤더 표로 풀린다")
    void driverTypeNamesResolve() throws Exception {
        try (Connection c = connect(); Statement s = c.createStatement()) {
            seed(s);
            Map<String, ColumnType> resolved = new LinkedHashMap<>();
            try (ResultSet rs = s.executeQuery(
                    "SELECT id, nm, sal, dt, CAST(a AS DECFLOAT) AS df, CAST(nm AS VARGRAPHIC(10)) AS vg FROM t")) {
                ResultSetMetaData meta = rs.getMetaData();
                for (int i = 1; i <= meta.getColumnCount(); i++) {
                    resolved.put(meta.getColumnLabel(i) + ":" + meta.getColumnTypeName(i),
                            ProxyWireTypeResolver.resolve(DbType.DB2, meta.getColumnTypeName(i),
                                    ProxyWireTypeResolver.TypeVocabulary.NATIVE));
                }
            }
            System.out.println("[db2-it] 드라이버 타입명 → 캐리어: " + resolved);
            assertThat(resolved.values())
                    .as("표에 없는 타입명이 있다 — 드라이버 철자를 표에 더할 것: %s", resolved)
                    .doesNotContain(ColumnType.OTHER);
            assertThat(resolved).containsValues(ColumnType.INTEGER, ColumnType.VARCHAR,
                    ColumnType.DECIMAL, ColumnType.TIMESTAMP);
        }
    }

    /** 미리보기 상한 조각(DbBrowseService.RowCap 의 DB2 분기)과 드라이버 캡이 실제로 행 수를 자른다. */
    @Test
    @DisplayName("행 상한 — FETCH FIRST 조각과 setMaxRows 둘 다 지켜진다")
    void rowCapsHold() throws Exception {
        try (Connection c = connect(); Statement s = c.createStatement()) {
            seed(s);
            int rows = 0;
            try (ResultSet rs = s.executeQuery("SELECT id FROM t FETCH FIRST 2 ROWS ONLY")) {
                while (rs.next()) rows++;
            }
            assertThat(rows).isEqualTo(2);

            try (Statement capped = c.createStatement()) {
                capped.setMaxRows(1);
                int seen = 0;
                try (ResultSet rs = capped.executeQuery("SELECT id FROM t")) {
                    while (rs.next()) seen++;
                }
                assertThat(seen).isEqualTo(1);
            }
        }
    }

    // ── 스키마 ────────────────────────────────────────────────────────

    /** 코퍼스({@code sqlast/dialect/db2.sql})가 참조하는 이름을 전부 갖는 장난감 스키마. 타입은 대체로 맞춘다. */
    private static void seed(Statement s) throws SQLException {
        for (String table : List.of("t", "t1", "t2")) {
            try {
                s.execute("DROP TABLE " + table);
            } catch (SQLException ignored) {
                // 없으면 그만이다 — Db2 LUW 에 DROP TABLE IF EXISTS 가 없는 판이 있다.
            }
        }
        s.execute("CREATE TABLE t (id INT NOT NULL, nm VARCHAR(40), a INT, b INT, dt TIMESTAMP,"
                + " dept VARCHAR(10), sal DECIMAL(10,2), amt DECIMAL(10,2), \"MixedCase\" INT)");
        s.execute("CREATE TABLE t1 (id INT)");
        s.execute("CREATE TABLE t2 (id INT)");
        s.execute("COMMENT ON COLUMN t.nm IS 'name of row'");
        s.execute("INSERT INTO t VALUES (1, 'a', 1, 2, CURRENT TIMESTAMP, 'd1', 10.5, 1, 1),"
                + " (2, 'b', 3, 4, CURRENT TIMESTAMP, 'd1', 20.5, 2, 2),"
                + " (3, 'c', 5, 6, CURRENT TIMESTAMP, 'd2', 30.5, 3, 3)");
        s.execute("INSERT INTO t1 VALUES (1), (2)");
        s.execute("INSERT INTO t2 VALUES (2), (3)");
    }

    private static List<String> corpus() {
        List<String> lines = new ArrayList<>();
        String path = "sqlast/dialect/db2.sql";
        try (InputStream stream = Db2SeamIntegrationTest.class.getClassLoader().getResourceAsStream(path)) {
            assertThat(stream).as("코퍼스 %s", path).isNotNull();
            for (String raw : new String(stream.readAllBytes(), StandardCharsets.UTF_8).split("\n")) {
                String text = raw.strip();
                if (text.isEmpty() || text.startsWith("--") || text.startsWith("!") || text.startsWith("?")) {
                    continue;
                }
                lines.add(text);
            }
        } catch (IOException e) {
            throw new IllegalStateException("코퍼스를 읽지 못했다: " + path, e);
        }
        assertThat(lines).isNotEmpty();
        return lines;
    }
}
