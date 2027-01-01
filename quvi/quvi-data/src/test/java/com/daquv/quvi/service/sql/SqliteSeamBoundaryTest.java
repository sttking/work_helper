package com.daquv.quvi.service.sql;

import com.daquv.quvi.dto.introspection.DbColumnMetadataDto;
import com.daquv.quvi.dto.introspection.DbSchemaSummaryDto;
import com.daquv.quvi.dto.introspection.DbTableMetadataDto;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.service.federation.FederationSliceSink;
import com.daquv.quvi.service.introspection.SqliteIntrospectionStrategy;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: boundary — quvi-data ↔ SQLite JDBC seam. 실제 드라이버와 실제 파일로 왕복한다. 풀은 운영 경로와
 * 같은 {@link JdbcDialectConfig#forConnection} 로 만든다 — 여기서 잠그는 것은 quvi-data 가 SQLite 에 대해 참이라고
 * 가정한 것들이다: 읽기 전용이 드라이버에서 강제되는지, 없는 경로가 빈 DB 로 생기지 않는지, 카탈로그 조회가
 * 먹는지, SQL 조각이 먹는지, 결과 헤더가 실제 값과 맞는지.
 */
class SqliteSeamBoundaryTest {

    @TempDir
    static Path tmp;

    private static Path dbFile;
    private static HikariDataSource pool;

    @BeforeAll
    static void createDatabase() throws Exception {
        dbFile = tmp.resolve("boundary.sqlite");
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + dbFile);
             Statement s = c.createStatement()) {
            // AUTOINCREMENT 는 엔진 내부 표 sqlite_sequence 를 만든다 — 목록에서 빠져야 한다.
            s.execute("CREATE TABLE orders(id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL,"
                    + " amt NUMERIC, rate REAL, ordered DATE, \"Free Meal Count\" INTEGER, memo)");
            s.execute("INSERT INTO orders(name, amt, rate, ordered, \"Free Meal Count\", memo) VALUES"
                    + " ('a', 1.25, 0.1, '2020-01-02', 3, 'x'), ('b', 2.5, 0.2, '2020-02-03', 4, 'y'),"
                    + " ('c', 3.75, 0.3, '2020-03-04', 5, 'z')");
            s.execute("CREATE VIEW big_orders AS SELECT * FROM orders WHERE amt > 2");
        }
        pool = new HikariDataSource(JdbcDialectConfig.forConnection(connection(dbFile.toString()), 0));
    }

    @AfterAll
    static void closePool() {
        if (pool != null) {
            pool.close();
        }
    }

    private static DbSource connection(String path) {
        return DbSource.builder()
                .id(31L)
                .dbType(DbType.SQLITE)
                .connectionType(ConnectionType.JDBC)
                .databaseName(path)
                .status("ACTIVE")
                .build();
    }

    @Test
    @DisplayName("읽기 전용으로 열린다 — 드라이버가 쓰기를 거절한다")
    void readOnlyIsEnforcedByTheDriver() throws Exception {
        try (Connection c = pool.getConnection();
             Statement s = c.createStatement()) {

            assertThatThrownBy(() -> s.execute("INSERT INTO orders(name) VALUES ('z')"))
                    .isInstanceOf(SQLException.class);
        }
    }

    @Test
    @DisplayName("없는 경로는 즉시 실패하고 파일이 생기지 않는다 — 빈 DB 를 만들어 '테이블 0개'로 위장하지 않는다")
    void missingFileFailsInsteadOfBeingCreated() {
        Path missing = tmp.resolve("does-not-exist.sqlite");
        HikariConfig cfg = JdbcDialectConfig.forConnection(connection(missing.toString()), 0);
        cfg.setInitializationFailTimeout(1);

        assertThatThrownBy(() -> new HikariDataSource(cfg).close())
                .isInstanceOf(RuntimeException.class);
        assertThat(Files.exists(missing)).isFalse();
    }

    @Test
    @DisplayName("카탈로그 조회 — 내부 표는 빠지고, 뷰는 뷰로, 컬럼은 선언 순서·NOT NULL 그대로")
    void introspectionReadsTheCatalog() {
        JdbcTemplateResolver resolver = mock(JdbcTemplateResolver.class);
        DbSource conn = connection(dbFile.toString());
        when(resolver.getJdbcTemplateByConnection(conn)).thenReturn(new JdbcTemplate(pool));
        when(resolver.introspect(eq(conn), any())).thenCallRealMethod();
        SqliteIntrospectionStrategy strategy = new SqliteIntrospectionStrategy(resolver);

        List<DbTableMetadataDto> tables = strategy.listTables(conn, strategy.defaultSchema(conn));
        assertThat(tables).extracting(DbTableMetadataDto::getTableName)
                .containsExactly("big_orders", "orders");
        assertThat(tables).extracting(DbTableMetadataDto::getTableType)
                .containsExactly("VIEW", "BASE TABLE");

        List<DbColumnMetadataDto> columns = strategy.listColumns(conn, "orders", null);
        assertThat(columns).extracting(DbColumnMetadataDto::getColumnName)
                .containsExactly("id", "name", "amt", "rate", "ordered", "Free Meal Count", "memo");
        assertThat(columns).extracting(DbColumnMetadataDto::getOrdinalPosition)
                .containsExactly(1, 2, 3, 4, 5, 6, 7);
        assertThat(columns.get(1).getIsNullable()).isFalse();
        assertThat(columns.get(2).getIsNullable()).isTrue();
        // 타입 없이 선언한 컬럼도 목록에 남는다.
        assertThat(columns.get(6).getMappedType()).isEqualTo("varchar");
    }

    @Test
    @DisplayName("schema 목록 — 연결한 파일이 main 하나로 나오고, 수는 목록 조회와 같은 범위(내부 표 제외)다")
    void schemaListMatchesTheTableList() {
        JdbcTemplateResolver resolver = mock(JdbcTemplateResolver.class);
        DbSource conn = connection(dbFile.toString());
        when(resolver.getJdbcTemplateByConnection(conn)).thenReturn(new JdbcTemplate(pool));
        when(resolver.introspect(eq(conn), any())).thenCallRealMethod();
        SqliteIntrospectionStrategy strategy = new SqliteIntrospectionStrategy(resolver);

        assertThat(strategy.listSchemas(conn)).hasValueSatisfying(schemas -> assertThat(schemas)
                .extracting(DbSchemaSummaryDto::getSchemaName, DbSchemaSummaryDto::getTableCount)
                .containsExactly(tuple("main", 2)));
    }

    @Test
    @DisplayName("schema 는 SQL 에 인라인되지만 따옴표로 인용을 깨지 못한다 — 없는 schema 로 실패할 뿐 끼운 행이 나오지 않는다")
    void quoteInSchemaDoesNotBreakOutOfTheIdentifier() {
        JdbcTemplateResolver resolver = mock(JdbcTemplateResolver.class);
        DbSource conn = connection(dbFile.toString());
        when(resolver.getJdbcTemplateByConnection(conn)).thenReturn(new JdbcTemplate(pool));
        when(resolver.introspect(eq(conn), any())).thenCallRealMethod();
        SqliteIntrospectionStrategy strategy = new SqliteIntrospectionStrategy(resolver);

        String schema = "main\".sqlite_master UNION SELECT 'injected', 'table' --";

        assertThatThrownBy(() -> strategy.listTables(conn, schema))
                .isInstanceOf(RuntimeException.class);
    }

    @Test
    @DisplayName("SQL 조각(인용 · CAST · 글자 수)이 그대로 먹는다")
    void sqlFragmentsWork() throws Exception {
        DbSource conn = connection(dbFile.toString());
        String column = DialectSyntax.quoteIdentifier(conn, "Free Meal Count");
        String sql = "SELECT " + DialectSyntax.castToString(conn, column) + " AS v, "
                + DialectSyntax.charLength(conn, "name") + " AS len FROM "
                + DialectSyntax.qualify(conn, null, "orders") + " ORDER BY id";

        try (Connection c = pool.getConnection();
             Statement s = c.createStatement();
             ResultSet rs = s.executeQuery(sql)) {

            assertThat(rs.next()).isTrue();
            // 인용이 문자열로 되읽혔다면 컬럼 값이 아니라 컬럼 이름이 나온다.
            assertThat(rs.getString("v")).isEqualTo("3");
            assertThat(rs.getInt("len")).isEqualTo(1);
        }
    }

    @Test
    @DisplayName("결과 헤더가 실제 값과 맞는다 — NUMERIC 이 정수로 잘리지 않고, DATE 헤더 아래 문자열이 실리지 않는다")
    void resultHeadersMatchTheValues() throws Exception {
        try (Connection c = pool.getConnection();
             Statement s = c.createStatement();
             ResultSet rs = s.executeQuery(
                     "SELECT id, amt, rate, ordered, memo, COUNT(*) AS n, AVG(amt) AS avg_amt"
                             + " FROM orders WHERE id = 1")) {

            List<ColumnHeader> columns = new ArrayList<>();
            List<Object[]> rows = new ArrayList<>();
            SqlExecutor.streamFederationSlice(rs, 1000, new FederationSliceSink() {
                @Override
                public void open(List<ColumnHeader> opened) {
                    columns.addAll(opened);
                }

                @Override
                public void accept(List<Object[]> batch) {
                    rows.addAll(batch);
                }

                @Override
                public void close() {
                }
            });

            assertThat(columns).extracting(ColumnHeader::type).containsExactly(
                    ColumnType.BIGINT, ColumnType.DOUBLE, ColumnType.DOUBLE, ColumnType.VARCHAR,
                    ColumnType.VARCHAR, ColumnType.BIGINT, ColumnType.DOUBLE);
            assertThat(rows.get(0)[1]).isEqualTo(1.25);
            assertThat(rows.get(0)[3]).isEqualTo("2020-01-02");
        }
    }

    /**
     * incident 2026-10-13 — Eval 채점이 첫 page 밖의 pred 행을 상한 {@code Integer.MAX_VALUE} 로 다시 읽을 때
     * 드라이버 캡이 {@code +1} 에서 음수로 넘쳐 {@code max row count must be >= 0} 으로 실패했다. 이 드라이버는
     * 음수 {@code setMaxRows} 를 거부하므로 실제 파일로 왕복해야 재현된다.
     */
    @Test
    @DisplayName("상한을 Integer.MAX_VALUE 로 준 한 페이지 읽기가 전부를 돌려준다 — 드라이버 캡이 음수로 넘치지 않는다")
    void unboundedPageReadDoesNotOverflowTheDriverCap() {
        DbSource conn = connection(dbFile.toString());
        JdbcTemplateResolver resolver = mock(JdbcTemplateResolver.class);
        when(resolver.getJdbcTemplateByConnection(any())).thenReturn(new JdbcTemplate(pool));
        SqlExecutor executor = new SqlExecutor(resolver, mock(BigQueryService.class), mock(SalesforceService.class), mock(ProxyService.class),
                JdbcSubjectSessions.off(), 0);
        ExecutableSql sql = ExecutableSqlFixtures.executable("SELECT id FROM orders ORDER BY id").sql();

        List<Object[]> rows = new ArrayList<>();
        SqlExecutor.RowBatchHandler sink = new SqlExecutor.RowBatchHandler() {
            @Override
            public void onHeader(List<ColumnHeader> columns) {
            }

            @Override
            public void onBatch(List<Object[]> batch) {
                rows.addAll(batch);
            }
        };

        boolean truncated = executor.streamBounded(sql, conn,
                new SqlExecutor.BoundedRead(List.of(), Integer.MAX_VALUE, 0, 2), "wf", "u", sink, Exemption.because("test"));
        assertThat(truncated).isFalse();
        assertThat(rows).extracting(r -> ((Number) r[0]).intValue()).containsExactly(1, 2, 3);

        // offset 이 있으면 offset + 상한도 넘친다 — 같은 경로의 두 번째 덧셈.
        rows.clear();
        truncated = executor.streamBounded(sql, conn,
                new SqlExecutor.BoundedRead(List.of(), Integer.MAX_VALUE, 1, 2), "wf", "u", sink, Exemption.because("test"));
        assertThat(truncated).isFalse();
        assertThat(rows).extracting(r -> ((Number) r[0]).intValue()).containsExactly(2, 3);
    }
}
