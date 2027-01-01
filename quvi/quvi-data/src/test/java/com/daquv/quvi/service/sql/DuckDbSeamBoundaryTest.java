package com.daquv.quvi.service.sql;

import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.service.introspection.IntrospectionSqlTemplates;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: boundary — quvi-data ↔ DuckDB JDBC seam. 실제 드라이버와 실제 파일로 왕복한다(임베디드라
 * 컨테이너가 필요 없다). 여기서 잠그는 것은 <b>quvi-data 가 DuckDB 에 대해 참이라고 가정한 것들</b>이다:
 * 조회 SQL 템플릿이 그대로 먹는지, 기본 schema 설정 문장이 먹는지, 인용부호가 맞는지,
 * 그리고 read-only 가 실제로 강제되는지.
 */
class DuckDbSeamBoundaryTest {

    private static Path dbFile;

    /** 조회 경로가 쓰는 값과 같은 방식으로 방언 토큰을 얻는다 — 토큰이 갈리면 템플릿 선택이 갈린다. */
    private static final String DIALECT = DbType.DUCKDB.toDialect();

    @BeforeAll
    static void createDatabase(@TempDir Path tmp) throws Exception {
        dbFile = tmp.resolve("boundary.duckdb");
        try (Connection c = DriverManager.getConnection(url());
             Statement s = c.createStatement()) {
            s.execute("CREATE SCHEMA sales");
            s.execute("CREATE TABLE sales.orders(id INTEGER, name VARCHAR, amt DECIMAL(10,2))");
            s.execute("COMMENT ON TABLE sales.orders IS 'order table'");
            s.execute("COMMENT ON COLUMN sales.orders.name IS 'customer name'");
            s.execute("INSERT INTO sales.orders VALUES (1,'a',1.5),(2,'b',2.5),(3,'c',3.5)");
        }
    }

    private static String url() {
        return "jdbc:duckdb:" + dbFile;
    }

    /** 운영 경로가 만드는 것과 같은 모양의 풀 — 읽기 전용 속성 포함. */
    private static HikariDataSource readOnlyPool(String schema) {
        HikariConfig cfg = new HikariConfig();
        cfg.setJdbcUrl(url());
        cfg.setDriverClassName("org.duckdb.DuckDBDriver");
        cfg.addDataSourceProperty("duckdb.read_only", "true");
        cfg.addDataSourceProperty("jdbc_stream_results", "true");
        cfg.setReadOnly(true);
        cfg.setMaximumPoolSize(2);
        if (schema != null) {
            cfg.setConnectionInitSql("USE \"" + schema + "\"");
        }
        return new HikariDataSource(cfg);
    }

    @Test
    @DisplayName("읽기 전용으로 열린다 — 쓰기가 통과하면 다중 인스턴스 배포에서 파일 락을 독점한다")
    void readOnlyIsEnforcedByTheDriver() throws Exception {
        try (HikariDataSource ds = readOnlyPool(null);
             Connection c = ds.getConnection();
             Statement s = c.createStatement()) {

            assertThatThrownBy(() -> s.execute("INSERT INTO sales.orders VALUES (9,'z',9.9)"))
                    .isInstanceOf(SQLException.class);
        }
    }

    @Test
    @DisplayName("읽기 전용 연결은 서로를 막지 않는다 — 이중화 배포의 전제")
    void concurrentReadOnlyConnectionsCoexist() throws Exception {
        try (HikariDataSource ds = readOnlyPool(null);
             Connection c1 = ds.getConnection();
             Connection c2 = ds.getConnection();
             Statement s1 = c1.createStatement();
             Statement s2 = c2.createStatement()) {

            assertThat(scalar(s1, "SELECT count(*) FROM sales.orders")).isEqualTo(3L);
            assertThat(scalar(s2, "SELECT count(*) FROM sales.orders")).isEqualTo(3L);
        }
    }

    @Test
    @DisplayName("없는 경로를 읽기 전용으로 열면 즉시 실패한다 — 빈 DB 를 만들어 '테이블 0개'로 위장하지 않는다")
    void missingFileFailsInsteadOfBeingCreated() {
        HikariConfig cfg = new HikariConfig();
        cfg.setJdbcUrl("jdbc:duckdb:" + dbFile.getParent().resolve("does-not-exist.duckdb"));
        cfg.setDriverClassName("org.duckdb.DuckDBDriver");
        cfg.addDataSourceProperty("duckdb.read_only", "true");
        cfg.setInitializationFailTimeout(1);

        assertThatThrownBy(() -> new HikariDataSource(cfg).close())
                .isInstanceOf(RuntimeException.class);
    }

    @Test
    @DisplayName("표준 카탈로그 조회 템플릿이 그대로 먹는다 — DuckDB 전용 조회 전략이 필요 없다는 전제")
    void ansiIntrospectionTemplatesWork() throws Exception {
        IntrospectionSqlTemplates.SqlAndParams tables =
                IntrospectionSqlTemplates.listTables("sales");
        IntrospectionSqlTemplates.SqlAndParams columns =
                IntrospectionSqlTemplates.listColumns("orders", "sales");

        try (HikariDataSource ds = readOnlyPool(null);
             Connection c = ds.getConnection()) {

            List<String> tableNames = new ArrayList<>();
            try (PreparedStatement ps = bind(c, tables); ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    assertThat(rs.getString("table_schema")).isEqualTo("sales");
                    tableNames.add(rs.getString("table_name"));
                }
            }
            assertThat(tableNames).containsExactly("orders");

            List<String> types = new ArrayList<>();
            try (PreparedStatement ps = bind(c, columns); ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    types.add(rs.getString("data_type"));
                    // 결과 셰이프가 ANSI 와 같아야 한다 — 한 컬럼이라도 없으면 조회가 통째로 터진다.
                    rs.getString("is_nullable");
                    rs.getInt("ordinal_position");
                    rs.getString("column_default");
                    rs.getObject("character_maximum_length");
                    rs.getObject("numeric_precision");
                    rs.getObject("numeric_scale");
                }
            }
            assertThat(types).containsExactly("INTEGER", "VARCHAR", "DECIMAL(10,2)");
        }
    }

    @Test
    @DisplayName("코멘트는 표준 카탈로그가 아니라 전용 테이블 함수에만 있다")
    void commentsComeFromTheVendorCatalog() throws Exception {
        try (HikariDataSource ds = readOnlyPool(null);
             Connection c = ds.getConnection();
             Statement s = c.createStatement()) {

            try (ResultSet rs = s.executeQuery(
                    "SELECT comment FROM duckdb_columns() WHERE schema_name='sales'"
                            + " AND table_name='orders' AND column_name='name'")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getString(1)).isEqualTo("customer name");
            }
            try (ResultSet rs = s.executeQuery(
                    "SELECT comment FROM duckdb_tables() WHERE schema_name='sales' AND table_name='orders'")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getString(1)).isEqualTo("order table");
            }
        }
    }

    @Test
    @DisplayName("기본 schema 설정 문장이 먹는다 — 안 먹으면 한정 없는 참조가 전부 깨진다")
    void defaultSchemaInitStatementApplies() throws Exception {
        try (HikariDataSource ds = readOnlyPool("sales");
             Connection c = ds.getConnection();
             Statement s = c.createStatement()) {

            assertThat(scalar(s, "SELECT count(*) FROM orders")).isEqualTo(3L);
        }
    }

    @Test
    @DisplayName("미리보기 SQL 조각(큰따옴표 · CAST · LIMIT)이 그대로 먹는다")
    void browseSqlFragmentsWork() throws Exception {
        try (HikariDataSource ds = readOnlyPool(null);
             Connection c = ds.getConnection();
             Statement s = c.createStatement();
             ResultSet rs = s.executeQuery(
                     "SELECT * FROM (\nSELECT CAST(\"name\" AS VARCHAR(4000)) AS n"
                             + " FROM \"sales\".\"orders\"\n) t LIMIT 2")) {

            int rows = 0;
            while (rs.next()) rows++;
            assertThat(rows).isEqualTo(2);
        }
    }

    /**
     * 드라이버 캡({@code setMaxRows})을 <b>조용히 무시한다</b>. 상한을 그 API 에만 맡기면 이 방언에서만
     * 무제한이 되므로, 읽기 루프의 행 카운트가 실제 상한이어야 한다. 이 성질이 바뀌더라도(드라이버가
     * 지키기 시작하더라도) 읽기 루프 쪽을 지우면 안 된다는 신호로 남긴다.
     */
    @Test
    @DisplayName("setMaxRows 는 이 드라이버에서 무시된다 — 행 상한의 근거로 쓸 수 없다")
    void driverIgnoresMaxRowsCap() throws Exception {
        try (HikariDataSource ds = readOnlyPool(null);
             Connection c = ds.getConnection();
             Statement s = c.createStatement()) {

            s.setMaxRows(1);
            int rows = 0;
            try (ResultSet rs = s.executeQuery("SELECT id FROM sales.orders")) {
                while (rs.next()) rows++;
            }
            assertThat(rows)
                    .as("드라이버 캡이 유일한 상한이라고 가정한 코드가 있으면 여기서 드러난다")
                    .isEqualTo(3);
        }
    }

    @Test
    @DisplayName("이 DB 가 실제로 뱉는 타입 이름이 어휘표에 있다 — 표가 갈리면 위임 경로가 OTHER 로 접힌다")
    void reportedTypeNamesAreInTheVocabulary() throws Exception {
        try (HikariDataSource ds = readOnlyPool(null);
             Connection c = ds.getConnection();
             Statement s = c.createStatement();
             ResultSet rs = s.executeQuery("SELECT id, name FROM sales.orders")) {

            assertThat(ColumnType.fromDuckDbToken(rs.getMetaData().getColumnTypeName(1)))
                    .isEqualTo(ColumnType.INTEGER);
            assertThat(ColumnType.fromDuckDbToken(rs.getMetaData().getColumnTypeName(2)))
                    .isEqualTo(ColumnType.VARCHAR);
        }
    }

    private static PreparedStatement bind(Connection c, IntrospectionSqlTemplates.SqlAndParams t)
            throws SQLException {
        PreparedStatement ps = c.prepareStatement(t.sql());
        for (int i = 0; i < t.params().size(); i++) {
            ps.setString(i + 1, String.valueOf(t.params().get(i)));
        }
        return ps;
    }

    private static long scalar(Statement s, String sql) throws SQLException {
        try (ResultSet rs = s.executeQuery(sql)) {
            rs.next();
            return rs.getLong(1);
        }
    }
}
