package com.daquv.quvi.service.introspection;

import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.service.sql.JdbcTemplateResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.ConnectionCallback;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — `InformationSchemaIntrospectionStrategy` 의 dialect-aware SQL contract
 *          (CLAUDE.md `DB compatibility` — Oracle/PG/MySQL/Maria/MSSQL 등 어떤 DBMS 도 벤더
 *          종속 없이 동작). 잠그는 invariant:
 *            (1) supportedTypes: PG / MySQL / Maria / MSSQL / DuckDB / Snowflake / Redshift (Oracle 은 별도 strategy)
 *            (2) defaultSchema 분기: PG → "public", MSSQL → "dbo", MySQL/Maria → databaseName
 *            (3) listTables SQL 바인딩: schema 파라미터 → `setString(1, schema)`,
 *                schema null 이면 `table_type IN ('BASE TABLE', 'VIEW')` + system schema 제외
 *                (`pg_catalog`, `information_schema`) — 함수도 테이블·뷰와 같은 system schema set 으로 제외
 *            (4) DbType 별 TVF (table-valued function) 처리:
 *                  PG → `pg_proc` 추가 쿼리 / MSSQL → `routines WHERE routine_type='FUNCTION'
 *                  AND data_type='TABLE'` 추가 쿼리 / MySQL → TVF 미지원이라 추가 쿼리 없음
 *            (5) object_type 정규화: `BASE TABLE` → `TABLE`, `VIEW` 유지, 함수는 `FUNCTION`
 *            (6) listColumns: schema/table 바인딩 + information_schema.columns 가 비면 함수
 *                 결과 컬럼 fallback (PG 한정)
 *            (7) 테이블 코멘트: dialect 별 mechanism — PG `pg_description objsubid=0` / MSSQL
 *                `sys.extended_properties MS_Description class=1 minor_id=0` / MySQL
 *                `INFORMATION_SCHEMA.TABLES TABLE_COMMENT <> 'VIEW'`
 *            (8) 결과에 FUNCTION row 만 있고 TABLE/VIEW 가 없으면 comment 쿼리 skip (최적화)
 *            (9) 한글 schema·table 이름도 DB 에 묻기 전에 거절하지 않고 바인드로만 싣는다
 *                (2026-11-09 솔루션렌탈 설치: `AI_<한글>` 테이블 컬럼 조회가 `Invalid identifier` 400)
 *           (10) 코멘트 행 하나의 이름이 null 이어도 나머지 행의 코멘트는 그대로 채운다
 *
 *          PreparedStatement / ResultSet 직접 mock 으로 captured SQL 문자열 패턴 assertion.
 *          DB 벤더 SQL 변경 시 깨져야 함 — 신뢰 경계 (introspection ↔ DB) 정착.
 */
@ExtendWith(MockitoExtension.class)
class InformationSchemaIntrospectionStrategyTest {

    @Mock
    private JdbcTemplateResolver jdbcTemplateResolver;
    @Mock
    private Connection connection;

    private InformationSchemaIntrospectionStrategy strategy;

    @BeforeEach
    void setUp() {
        strategy = new InformationSchemaIntrospectionStrategy(jdbcTemplateResolver);
    }

    @Test
    void supportedTypes_covers_PG_MySQL_Maria_MSSQL_DuckDB_Snowflake_Redshift() {
        assertThat(strategy.supportedTypes())
                .containsExactlyInAnyOrder(
                        DbType.POSTGRESQL,
                        DbType.MYSQL,
                        DbType.MARIA,
                        DbType.MSSQL,
                        DbType.DUCKDB,
                        DbType.SNOWFLAKE,
                        DbType.REDSHIFT);
    }

    @Test
    void defaultSchema_Redshift_is_public() {
        assertThat(strategy.defaultSchema(conn(DbType.REDSHIFT, "dev"))).isEqualTo("public");
    }

    /**
     * DuckDB 의 databaseName 슬롯은 파일 경로라 MySQL 처럼 schema 이름으로 재사용할 수 없다.
     * 경로가 기본 schema 로 새면 카탈로그 조회가 통째로 빈 결과가 된다.
     */
    @Test
    void defaultSchema_DuckDB_is_main_not_the_file_path() {
        assertThat(strategy.defaultSchema(conn(DbType.DUCKDB, "/srv/data/sales.duckdb")))
                .isEqualTo("main");
    }

    @Test
    void defaultSchema_PG_is_public() {
        assertThat(strategy.defaultSchema(conn(DbType.POSTGRESQL, "db"))).isEqualTo("public");
    }

    @Test
    void defaultSchema_MSSQL_is_dbo() {
        assertThat(strategy.defaultSchema(conn(DbType.MSSQL, "db"))).isEqualTo("dbo");
    }

    @Test
    void defaultSchema_MySQL_is_databaseName() {
        assertThat(strategy.defaultSchema(conn(DbType.MYSQL, "mydb"))).isEqualTo("mydb");
    }

    @Test
    void defaultSchema_Maria_is_databaseName() {
        assertThat(strategy.defaultSchema(conn(DbType.MARIA, "mydb"))).isEqualTo("mydb");
    }

    @Test
    void listTables_with_schema_binds_schema_and_runs_function_query_too() throws Exception {
        DbSource c = conn(DbType.POSTGRESQL, "db");
        PreparedStatement ps = mock(PreparedStatement.class);
        ResultSet rs = mock(ResultSet.class);
        when(rs.next()).thenReturn(false);
        when(ps.executeQuery()).thenReturn(rs);
        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        when(connection.prepareStatement(sqlCaptor.capture())).thenReturn(ps);
        stubJdbc(c);

        strategy.listTables(c, "public");

        List<String> sqls = sqlCaptor.getAllValues();
        // tables/views 쿼리 1회 + functions 쿼리 1회 (PG)
        assertThat(sqls).anyMatch(s -> s.contains("FROM information_schema.tables WHERE table_schema = ?"));
        assertThat(sqls).anyMatch(s -> s.contains("FROM pg_proc p"));
        verify(ps, atLeastOnce()).setString(1, "public");
    }

    @Test
    void listTables_without_schema_filters_table_and_view_only_and_excludes_system_schemas() throws Exception {
        DbSource c = conn(DbType.POSTGRESQL, "db");
        PreparedStatement ps = mock(PreparedStatement.class);
        ResultSet rs = mock(ResultSet.class);
        when(rs.next()).thenReturn(false);
        when(ps.executeQuery()).thenReturn(rs);
        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        when(connection.prepareStatement(sqlCaptor.capture())).thenReturn(ps);
        stubJdbc(c);

        strategy.listTables(c, null);

        List<String> sqls = sqlCaptor.getAllValues();
        assertThat(sqls).anyMatch(s -> s.contains("table_type IN ('BASE TABLE', 'VIEW')"));
        assertThat(sqls).anyMatch(s -> s.contains("n.nspname NOT IN (?, ?)"));
    }

    /** 함수는 SQL 로, 테이블·뷰는 Java 로 거르지만 같은 시스템 schema set 이어야 두 쪽에 같은 schema 가 빠진다. */
    @Test
    void listTables_without_schema_excludes_same_system_schemas_from_functions_as_from_tables() throws Exception {
        DbSource c = conn(DbType.MSSQL, "db");
        PreparedStatement psTables = mock(PreparedStatement.class);
        PreparedStatement psFunctions = mock(PreparedStatement.class);
        ResultSet rsTables = mock(ResultSet.class);
        when(rsTables.next()).thenReturn(true, true, false);
        when(rsTables.getString("table_name")).thenReturn("orders", "role_view");
        when(rsTables.getString("table_schema")).thenReturn("dbo", "db_ddladmin");
        when(rsTables.getString("table_type")).thenReturn("BASE TABLE", "VIEW");
        when(psTables.executeQuery()).thenReturn(rsTables);
        ResultSet rsFunctions = mock(ResultSet.class);
        when(rsFunctions.next()).thenReturn(false);
        when(psFunctions.executeQuery()).thenReturn(rsFunctions);
        when(connection.prepareStatement(anyString())).thenAnswer(inv ->
                ((String) inv.getArgument(0)).contains("information_schema.routines") ? psFunctions : psTables);
        stubJdbc(c);

        var tables = strategy.listTables(c, null);

        assertThat(tables).extracting("tableName").containsExactly("orders");
        ArgumentCaptor<String> bound = ArgumentCaptor.forClass(String.class);
        verify(psFunctions, atLeastOnce()).setString(anyInt(), bound.capture());
        assertThat(bound.getAllValues()).contains("db_ddladmin", "sys", "information_schema");
    }

    @Test
    void listTables_for_mysql_skips_function_query() throws Exception {
        DbSource c = conn(DbType.MYSQL, "db");
        PreparedStatement ps = mock(PreparedStatement.class);
        ResultSet rs = mock(ResultSet.class);
        when(rs.next()).thenReturn(false);
        when(ps.executeQuery()).thenReturn(rs);
        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        when(connection.prepareStatement(sqlCaptor.capture())).thenReturn(ps);
        stubJdbc(c);

        strategy.listTables(c, "db");

        List<String> sqls = sqlCaptor.getAllValues();
        // MySQL은 TVF 미지원이라 routines/pg_proc 호출 없음
        assertThat(sqls).hasSize(1);
        assertThat(sqls.get(0)).contains("information_schema.tables");
    }

    @Test
    void listTables_for_mssql_includes_routine_function_query() throws Exception {
        DbSource c = conn(DbType.MSSQL, "db");
        PreparedStatement ps = mock(PreparedStatement.class);
        ResultSet rs = mock(ResultSet.class);
        when(rs.next()).thenReturn(false);
        when(ps.executeQuery()).thenReturn(rs);
        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        when(connection.prepareStatement(sqlCaptor.capture())).thenReturn(ps);
        stubJdbc(c);

        strategy.listTables(c, "dbo");

        List<String> sqls = sqlCaptor.getAllValues();
        assertThat(sqls).anyMatch(s -> s.contains("information_schema.routines")
                && s.contains("routine_type = 'FUNCTION'") && s.contains("data_type = 'TABLE'"));
    }

    @Test
    void listTables_normalizes_objectType_for_BASE_TABLE_and_VIEW() throws Exception {
        DbSource c = conn(DbType.POSTGRESQL, "db");
        PreparedStatement ps = mock(PreparedStatement.class);
        ResultSet rs = mock(ResultSet.class);
        // 첫 쿼리(tables): BASE TABLE 1, VIEW 1. 두번째 쿼리(pg_proc): 비어있음
        when(rs.next()).thenReturn(true, true, false, false);
        when(rs.getString("table_name")).thenReturn("orders", "active_orders_v");
        when(rs.getString("table_schema")).thenReturn("public", "public");
        when(rs.getString("table_type")).thenReturn("BASE TABLE", "VIEW");
        when(ps.executeQuery()).thenReturn(rs);
        when(connection.prepareStatement(anyString())).thenReturn(ps);
        stubJdbc(c);

        var tables = strategy.listTables(c, "public");

        assertThat(tables).extracting("tableName", "objectType")
                .contains(tuple("orders", "TABLE"), tuple("active_orders_v", "VIEW"));
    }

    @Test
    void listColumns_binds_table_and_schema() throws Exception {
        DbSource c = conn(DbType.POSTGRESQL, "db");
        PreparedStatement ps = mock(PreparedStatement.class);
        ResultSet rs = mock(ResultSet.class);
        // listColumns 호출 후 populateColumnComments가 이어지는데, 컬럼이 없으므로 noop
        // 컬럼이 비면 함수 결과 컬럼 fallback도 실행됨 (PG: pg_proc 쿼리)
        when(rs.next()).thenReturn(false);
        when(ps.executeQuery()).thenReturn(rs);
        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        when(connection.prepareStatement(sqlCaptor.capture())).thenReturn(ps);
        stubJdbc(c);

        strategy.listColumns(c, "users", "public");

        assertThat(sqlCaptor.getAllValues().get(0))
                .contains("FROM information_schema.columns WHERE table_name = ?")
                .contains("AND table_schema = ?");
        // 함수 컬럼 fallback이 실행되었는지 (information_schema.columns가 비었기 때문)
        assertThat(sqlCaptor.getAllValues()).anyMatch(s -> s.contains("FROM pg_proc p"));
        verify(ps, atLeastOnce()).setString(1, "users");
        verify(ps, atLeastOnce()).setString(2, "public");
    }

    @Test
    void listColumns_binds_korean_table_and_schema_without_inlining() throws Exception {
        DbSource c = conn(DbType.POSTGRESQL, "db");
        PreparedStatement ps = mock(PreparedStatement.class);
        ResultSet rs = mock(ResultSet.class);
        when(rs.next()).thenReturn(false);
        when(ps.executeQuery()).thenReturn(rs);
        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        when(connection.prepareStatement(sqlCaptor.capture())).thenReturn(ps);
        stubJdbc(c);

        strategy.listColumns(c, "AI_매출", "영업");

        assertThat(sqlCaptor.getAllValues()).noneMatch(sql -> sql.contains("매출") || sql.contains("영업"));
        verify(ps, atLeastOnce()).setString(1, "AI_매출");
        verify(ps, atLeastOnce()).setString(2, "영업");
    }

    @Test
    void listColumns_skips_function_fallback_when_information_schema_returns_rows() throws Exception {
        DbSource c = conn(DbType.POSTGRESQL, "db");
        PreparedStatement ps = mock(PreparedStatement.class);
        ResultSet rs = mock(ResultSet.class);
        // 첫 row (information_schema.columns) 1건, 그 다음 호출들은 false (comments 쿼리만 추가 실행)
        when(rs.next()).thenReturn(true, false, false);
        when(rs.getString("column_name")).thenReturn("id");
        when(rs.getString("data_type")).thenReturn("integer");
        when(rs.getString("is_nullable")).thenReturn("NO");
        when(rs.getInt("ordinal_position")).thenReturn(1);
        when(ps.executeQuery()).thenReturn(rs);
        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        when(connection.prepareStatement(sqlCaptor.capture())).thenReturn(ps);
        stubJdbc(c);

        strategy.listColumns(c, "users", "public");

        // information_schema.columns가 결과를 반환했으므로 pg_proc fallback은 호출되면 안 됨
        assertThat(sqlCaptor.getAllValues()).noneMatch(s -> s.contains("FROM pg_proc p"));
    }

    @Test
    void listTables_for_mssql_fetches_extended_property_table_comment() throws Exception {
        DbSource c = conn(DbType.MSSQL, "db");
        PreparedStatement psTables = mock(PreparedStatement.class);
        PreparedStatement psComments = mock(PreparedStatement.class);
        PreparedStatement psEmpty = mock(PreparedStatement.class);

        // tables 쿼리: 1 row (dbo.users, BASE TABLE)
        ResultSet rsTables = mock(ResultSet.class);
        when(rsTables.next()).thenReturn(true, false);
        when(rsTables.getString("table_name")).thenReturn("users");
        when(rsTables.getString("table_schema")).thenReturn("dbo");
        when(rsTables.getString("table_type")).thenReturn("BASE TABLE");
        when(psTables.executeQuery()).thenReturn(rsTables);

        // comments 쿼리: 1 row (users → 사용자 테이블)
        ResultSet rsComments = mock(ResultSet.class);
        when(rsComments.next()).thenReturn(true, false);
        when(rsComments.getString("table_name")).thenReturn("users");
        when(rsComments.getString("table_comment")).thenReturn("사용자 테이블");
        when(psComments.executeQuery()).thenReturn(rsComments);

        ResultSet rsEmpty = mock(ResultSet.class);
        when(rsEmpty.next()).thenReturn(false);
        when(psEmpty.executeQuery()).thenReturn(rsEmpty);

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        when(connection.prepareStatement(sqlCaptor.capture())).thenAnswer(inv -> {
            String sql = inv.getArgument(0);
            if (sql.contains("information_schema.tables")) return psTables;
            if (sql.contains("sys.extended_properties") && sql.contains("minor_id = 0")) return psComments;
            return psEmpty;
        });
        stubJdbc(c);

        var tables = strategy.listTables(c, "dbo");

        assertThat(sqlCaptor.getAllValues())
                .anyMatch(s -> s.contains("sys.extended_properties")
                        && s.contains("MS_Description")
                        && s.contains("ep.class = 1")
                        && s.contains("minor_id = 0"));
        assertThat(tables).hasSize(1);
        assertThat(tables.get(0).getComment()).isEqualTo("사용자 테이블");
    }

    @Test
    void listTables_for_postgres_fetches_pg_description_table_comment() throws Exception {
        DbSource c = conn(DbType.POSTGRESQL, "db");
        PreparedStatement psTables = mock(PreparedStatement.class);
        PreparedStatement psComments = mock(PreparedStatement.class);
        PreparedStatement psEmpty = mock(PreparedStatement.class);

        ResultSet rsTables = mock(ResultSet.class);
        when(rsTables.next()).thenReturn(true, false);
        when(rsTables.getString("table_name")).thenReturn("users");
        when(rsTables.getString("table_schema")).thenReturn("public");
        when(rsTables.getString("table_type")).thenReturn("BASE TABLE");
        when(psTables.executeQuery()).thenReturn(rsTables);

        ResultSet rsComments = mock(ResultSet.class);
        when(rsComments.next()).thenReturn(true, false);
        when(rsComments.getString("table_name")).thenReturn("users");
        when(rsComments.getString("table_comment")).thenReturn("user table");
        when(psComments.executeQuery()).thenReturn(rsComments);

        ResultSet rsEmpty = mock(ResultSet.class);
        when(rsEmpty.next()).thenReturn(false);
        when(psEmpty.executeQuery()).thenReturn(rsEmpty);

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        when(connection.prepareStatement(sqlCaptor.capture())).thenAnswer(inv -> {
            String sql = inv.getArgument(0);
            if (sql.contains("information_schema.tables")) return psTables;
            if (sql.contains("pg_description") && sql.contains("objsubid = 0")) return psComments;
            return psEmpty;
        });
        stubJdbc(c);

        var tables = strategy.listTables(c, "public");

        assertThat(sqlCaptor.getAllValues())
                .anyMatch(s -> s.contains("pg_description")
                        && s.contains("d.objsubid = 0"));
        assertThat(tables).hasSize(1);
        assertThat(tables.get(0).getComment()).isEqualTo("user table");
    }

    @Test
    void listTables_for_mysql_fetches_information_schema_table_comment() throws Exception {
        DbSource c = conn(DbType.MYSQL, "db");
        PreparedStatement psTables = mock(PreparedStatement.class);
        PreparedStatement psComments = mock(PreparedStatement.class);

        ResultSet rsTables = mock(ResultSet.class);
        when(rsTables.next()).thenReturn(true, false);
        when(rsTables.getString("table_name")).thenReturn("orders");
        when(rsTables.getString("table_schema")).thenReturn("db");
        when(rsTables.getString("table_type")).thenReturn("BASE TABLE");
        when(psTables.executeQuery()).thenReturn(rsTables);

        ResultSet rsComments = mock(ResultSet.class);
        when(rsComments.next()).thenReturn(true, false);
        when(rsComments.getString("TABLE_NAME")).thenReturn("orders");
        when(rsComments.getString("TABLE_COMMENT")).thenReturn("주문 테이블");
        when(psComments.executeQuery()).thenReturn(rsComments);

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        when(connection.prepareStatement(sqlCaptor.capture())).thenAnswer(inv -> {
            String sql = inv.getArgument(0);
            if (sql.contains("information_schema.tables")) return psTables;
            if (sql.contains("INFORMATION_SCHEMA.TABLES") && sql.contains("TABLE_COMMENT")) return psComments;
            // MySQL은 TVF 미지원이라 추가 SQL이 없어야 함
            throw new AssertionError("Unexpected SQL: " + sql);
        });
        stubJdbc(c);

        var tables = strategy.listTables(c, "db");

        assertThat(sqlCaptor.getAllValues())
                .anyMatch(s -> s.contains("INFORMATION_SCHEMA.TABLES")
                        && s.contains("TABLE_COMMENT")
                        && s.contains("TABLE_COMMENT <> 'VIEW'"));
        assertThat(tables).hasSize(1);
        assertThat(tables.get(0).getComment()).isEqualTo("주문 테이블");
    }

    @Test
    void listTables_keeps_other_table_comments_when_one_comment_row_has_null_name() throws Exception {
        DbSource c = conn(DbType.MYSQL, "db");
        PreparedStatement psTables = mock(PreparedStatement.class);
        PreparedStatement psComments = mock(PreparedStatement.class);

        ResultSet rsTables = mock(ResultSet.class);
        when(rsTables.next()).thenReturn(true, false);
        when(rsTables.getString("table_name")).thenReturn("orders");
        when(rsTables.getString("table_schema")).thenReturn("db");
        when(rsTables.getString("table_type")).thenReturn("BASE TABLE");
        when(psTables.executeQuery()).thenReturn(rsTables);

        ResultSet rsComments = mock(ResultSet.class);
        when(rsComments.next()).thenReturn(true, true, false);
        when(rsComments.getString("TABLE_NAME")).thenReturn(null, "orders");
        when(rsComments.getString("TABLE_COMMENT")).thenReturn("이름 없는 행", "주문 테이블");
        when(psComments.executeQuery()).thenReturn(rsComments);

        when(connection.prepareStatement(anyString())).thenAnswer(inv -> {
            String sql = inv.getArgument(0);
            if (sql.contains("information_schema.tables")) return psTables;
            if (sql.contains("INFORMATION_SCHEMA.TABLES") && sql.contains("TABLE_COMMENT")) return psComments;
            throw new AssertionError("Unexpected SQL: " + sql);
        });
        stubJdbc(c);

        var tables = strategy.listTables(c, "db");

        assertThat(tables).hasSize(1);
        assertThat(tables.get(0).getComment()).isEqualTo("주문 테이블");
    }

    @Test
    void listTables_skips_function_object_for_table_comment_query() throws Exception {
        DbSource c = conn(DbType.POSTGRESQL, "db");
        PreparedStatement psTables = mock(PreparedStatement.class);
        PreparedStatement psFunctions = mock(PreparedStatement.class);

        // tables: empty, functions: 1 row (FUNCTION만)
        ResultSet rsTablesEmpty = mock(ResultSet.class);
        when(rsTablesEmpty.next()).thenReturn(false);
        when(psTables.executeQuery()).thenReturn(rsTablesEmpty);

        ResultSet rsFunctions = mock(ResultSet.class);
        when(rsFunctions.next()).thenReturn(true, false);
        when(rsFunctions.getString("table_name")).thenReturn("recent_users");
        when(rsFunctions.getString("table_schema")).thenReturn("public");
        when(psFunctions.executeQuery()).thenReturn(rsFunctions);

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        when(connection.prepareStatement(sqlCaptor.capture())).thenAnswer(inv -> {
            String sql = inv.getArgument(0);
            if (sql.contains("information_schema.tables")) return psTables;
            if (sql.contains("pg_proc")) return psFunctions;
            // 함수만 있으면 코멘트 쿼리는 호출되지 않아야 함 — 호출되면 명시적으로 실패
            throw new AssertionError("Unexpected SQL: " + sql);
        });
        stubJdbc(c);

        var tables = strategy.listTables(c, "public");

        // 결과는 FUNCTION 하나뿐이라 table-comment 쿼리는 실행되면 안 됨
        assertThat(tables).hasSize(1);
        assertThat(tables.get(0).getObjectType()).isEqualTo("FUNCTION");
        assertThat(sqlCaptor.getAllValues()).noneMatch(s -> s.contains("pg_description"));
    }

    @Test
    void listColumns_for_mssql_fetches_extended_property_comments() throws Exception {
        DbSource c = conn(DbType.MSSQL, "db");
        PreparedStatement ps = mock(PreparedStatement.class);
        ResultSet rs = mock(ResultSet.class);
        when(rs.next()).thenReturn(true, false, false);
        when(rs.getString("column_name")).thenReturn("id");
        when(rs.getString("data_type")).thenReturn("int");
        when(rs.getString("is_nullable")).thenReturn("NO");
        when(rs.getInt("ordinal_position")).thenReturn(1);
        when(ps.executeQuery()).thenReturn(rs);
        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        when(connection.prepareStatement(sqlCaptor.capture())).thenReturn(ps);
        stubJdbc(c);

        strategy.listColumns(c, "users", "dbo");

        assertThat(sqlCaptor.getAllValues())
                .anyMatch(s -> s.contains("sys.extended_properties")
                        && s.contains("MS_Description")
                        && s.contains("ep.class = 1"));
    }

    private DbSource conn(DbType type, String databaseName) {
        return DbSource.builder().id(1L).dbType(type).databaseName(databaseName).build();
    }

    @SuppressWarnings("unchecked")
    private void stubJdbc(DbSource c) throws Exception {
        when(jdbcTemplateResolver.introspect(eq(c), any())).thenAnswer(inv -> {
            ConnectionCallback<Object> cb = inv.getArgument(1);
            return cb.doInConnection(connection);
        });
    }
}
