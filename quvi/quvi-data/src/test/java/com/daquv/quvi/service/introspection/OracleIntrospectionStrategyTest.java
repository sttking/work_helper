package com.daquv.quvi.service.introspection;

import com.daquv.quvi.dto.introspection.DbTableMetadataDto;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.service.sql.JdbcTemplateResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.ConnectionCallback;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — `OracleIntrospectionStrategy` 의 Oracle dialect SQL contract
 *          (CLAUDE.md `DB compatibility` — Oracle 은 information_schema 가 없어 별도 strategy).
 *            (1) supportedTypes: ORACLE·TIBERO. defaultSchema = null (Oracle 은 USER 가 schema)
 *            (2) listTables 분기:
 *                  schema 있음 → `all_tables/all_views/all_objects WHERE owner = ?`
 *                  schema 없음 → `user_tables/user_views/user_objects` (USER as owner)
 *            (3) `ALL_TAB_COMMENTS` 로 테이블 코멘트 (Oracle 의 COMMENT ON TABLE 저장소)
 *            (4) FUNCTION-only 결과면 ALL_TAB_COMMENTS 쿼리 skip (최적화)
 *            (5) NUMBER 타입 재구성: `buildOracleFullType("NUMBER",19,2)` → `"NUMBER(19,2)"`,
 *                scale=0 → `"NUMBER(10)"`, NUMBER 외 타입 → 그대로, null → "varchar" fallback
 *
 *          Purpose: incident (2026-11-11) — 따옴표로 만든 혼합 대소문자 이름("Orders")이 목록에는 나오는데 컬럼이 비어 보이던
          결함. 받은 이름 그대로 먼저 바인드하고 비었을 때만 대문자로 접는다.

          Purpose: incident — Oracle `LONG` 타입 (`data_default` 컬럼) 읽기 순서 회귀 차단.
 *          Oracle JDBC 는 LONG 컬럼을 ResultSet 의 *다른 컬럼* 들 *전에* getString 으로 읽어야
 *          한다. 안 그러면 ORA-17027 "Stream has already been closed". 두 테스트가 같이 잠금:
 *            - SQL: `SELECT data_default, ...` 첫 컬럼 위치 (regex `^SELECT data_default,`)
 *            - 호출 순서: `InOrder` 로 `getString("data_default")` 가 다른 getString 보다 먼저
 *          한 곳만 깨뜨려도 prod 에서 컬럼 메타데이터 추출 전체가 무너지므로 두 잠금 필요.
 */
@ExtendWith(MockitoExtension.class)
class OracleIntrospectionStrategyTest {

    @Mock
    private JdbcTemplateResolver jdbcTemplateResolver;
    @Mock
    private Connection connection;

    private OracleIntrospectionStrategy strategy;

    @BeforeEach
    void setUp() {
        strategy = new OracleIntrospectionStrategy(jdbcTemplateResolver);
    }

    @Test
    void supportedTypes_are_ORACLE_and_TIBERO() {
        assertThat(strategy.supportedTypes()).containsExactlyInAnyOrder(DbType.ORACLE, DbType.TIBERO);
    }

    @Test
    void defaultSchema_is_null() {
        DbSource conn = DbSource.builder().id(1L).dbType(DbType.ORACLE).build();
        assertThat(strategy.defaultSchema(conn)).isNull();
    }

    // ── listTables ──

    @Test
    void listTables_with_schema_runs_table_view_function_queries() throws Exception {
        DbSource conn = oracleConn();
        PreparedStatement ps = mock(PreparedStatement.class);
        ResultSet rs = mock(ResultSet.class);
        when(rs.next()).thenReturn(false);
        when(ps.executeQuery()).thenReturn(rs);
        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        when(connection.prepareStatement(sqlCaptor.capture())).thenReturn(ps);

        stubJdbcExecute(conn);

        strategy.listTables(conn, "QVDEV");

        List<String> sqls = sqlCaptor.getAllValues();
        assertThat(sqls).anyMatch(s -> s.contains("FROM all_tables WHERE owner = ?"));
        assertThat(sqls).anyMatch(s -> s.contains("FROM all_views WHERE owner = ?"));
        assertThat(sqls).anyMatch(s -> s.contains("FROM all_objects")
                && s.contains("object_type = 'FUNCTION'"));
        verify(ps, atLeastOnce()).setString(1, "QVDEV");
    }

    @Test
    void listTables_without_schema_uses_user_views_with_USER_as_owner() throws Exception {
        DbSource conn = oracleConn();
        PreparedStatement ps = mock(PreparedStatement.class);
        ResultSet rs = mock(ResultSet.class);
        when(rs.next()).thenReturn(false);
        when(ps.executeQuery()).thenReturn(rs);
        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        when(connection.prepareStatement(sqlCaptor.capture())).thenReturn(ps);

        stubJdbcExecute(conn);

        strategy.listTables(conn, null);

        List<String> sqls = sqlCaptor.getAllValues();
        assertThat(sqls).anyMatch(s -> s.contains("FROM user_tables") && s.contains("USER AS owner"));
        assertThat(sqls).anyMatch(s -> s.contains("FROM user_views") && s.contains("USER AS owner"));
        assertThat(sqls).anyMatch(s -> s.contains("FROM user_objects")
                && s.contains("object_type = 'FUNCTION'"));
    }

    // 휴지통에 남은 drop 된 테이블(BIN$...)이 목록에 섞여 import·Drift Watch 로 새지 않게 두 경로 모두 거른다.
    @Test
    void listTables_table_queries_exclude_recycle_bin_names() throws Exception {
        DbSource conn = oracleConn();
        PreparedStatement ps = mock(PreparedStatement.class);
        ResultSet rs = mock(ResultSet.class);
        when(rs.next()).thenReturn(false);
        when(ps.executeQuery()).thenReturn(rs);
        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        when(connection.prepareStatement(sqlCaptor.capture())).thenReturn(ps);

        stubJdbcExecute(conn);

        strategy.listTables(conn, "QVDEV");
        strategy.listTables(conn, null);

        List<String> tableSqls = sqlCaptor.getAllValues().stream()
                .filter(s -> s.contains("FROM all_tables") || s.contains("FROM user_tables"))
                .toList();
        assertThat(tableSqls).hasSize(2).allMatch(s -> s.contains("table_name NOT LIKE 'BIN$%'"));
    }

    @Test
    void listTables_normalizes_object_type_to_TABLE() throws Exception {
        DbSource conn = oracleConn();
        PreparedStatement ps = mock(PreparedStatement.class);
        ResultSet rs = mock(ResultSet.class);
        // 첫 쿼리(table) 1건, 이후는 비어있음
        when(rs.next()).thenReturn(true, false);
        when(rs.getString("table_name")).thenReturn("EMP");
        when(rs.getString("owner")).thenReturn("QVDEV");
        when(rs.getObject("num_rows")).thenReturn(1234L);
        when(rs.getLong("num_rows")).thenReturn(1234L);
        when(ps.executeQuery()).thenReturn(rs);
        when(connection.prepareStatement(anyString())).thenReturn(ps);

        stubJdbcExecute(conn);

        List<DbTableMetadataDto> tables = strategy.listTables(conn, "QVDEV");

        assertThat(tables).hasSize(1);
        assertThat(tables.get(0).getTableName()).isEqualTo("EMP");
        assertThat(tables.get(0).getTableSchema()).isEqualTo("QVDEV");
        assertThat(tables.get(0).getTableType()).isEqualTo("TABLE");
        assertThat(tables.get(0).getObjectType()).isEqualTo("TABLE");
        assertThat(tables.get(0).getRowCount()).isEqualTo(1234L);
    }

    @Test
    void listTables_populates_table_comment_from_ALL_TAB_COMMENTS() throws Exception {
        DbSource conn = oracleConn();
        PreparedStatement psTables = mock(PreparedStatement.class);
        PreparedStatement psEmpty = mock(PreparedStatement.class);
        PreparedStatement psComments = mock(PreparedStatement.class);

        // all_tables: 1 row
        ResultSet rsTables = mock(ResultSet.class);
        when(rsTables.next()).thenReturn(true, false);
        when(rsTables.getString("table_name")).thenReturn("EMP");
        when(rsTables.getString("owner")).thenReturn("QVDEV");
        when(rsTables.getObject("num_rows")).thenReturn(null);
        when(psTables.executeQuery()).thenReturn(rsTables);

        // ALL_TAB_COMMENTS: 1 row
        ResultSet rsComments = mock(ResultSet.class);
        when(rsComments.next()).thenReturn(true, false);
        when(rsComments.getString("TABLE_NAME")).thenReturn("EMP");
        when(rsComments.getString("COMMENTS")).thenReturn("직원 테이블");
        when(psComments.executeQuery()).thenReturn(rsComments);

        ResultSet rsEmpty = mock(ResultSet.class);
        when(rsEmpty.next()).thenReturn(false);
        when(psEmpty.executeQuery()).thenReturn(rsEmpty);

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        when(connection.prepareStatement(sqlCaptor.capture())).thenAnswer(inv -> {
            String sql = inv.getArgument(0);
            if (sql.contains("FROM all_tables")) return psTables;
            if (sql.contains("ALL_TAB_COMMENTS")) return psComments;
            return psEmpty;
        });

        stubJdbcExecute(conn);
        List<DbTableMetadataDto> tables = strategy.listTables(conn, "QVDEV");

        assertThat(sqlCaptor.getAllValues())
                .anyMatch(s -> s.contains("FROM ALL_TAB_COMMENTS WHERE OWNER = ?"));
        assertThat(tables).hasSize(1);
        assertThat(tables.get(0).getComment()).isEqualTo("직원 테이블");
    }

    @Test
    void listTables_skips_function_object_for_comment_query() throws Exception {
        DbSource conn = oracleConn();
        PreparedStatement psTables = mock(PreparedStatement.class);
        PreparedStatement psFunctions = mock(PreparedStatement.class);
        PreparedStatement psEmpty = mock(PreparedStatement.class);

        // all_tables: empty, all_objects(FUNCTION): 1 row
        ResultSet rsTablesEmpty = mock(ResultSet.class);
        when(rsTablesEmpty.next()).thenReturn(false);
        when(psTables.executeQuery()).thenReturn(rsTablesEmpty);

        ResultSet rsFunctions = mock(ResultSet.class);
        when(rsFunctions.next()).thenReturn(true, false);
        when(rsFunctions.getString("object_name")).thenReturn("FN1");
        when(rsFunctions.getString("owner")).thenReturn("QVDEV");
        when(psFunctions.executeQuery()).thenReturn(rsFunctions);

        ResultSet rsEmpty = mock(ResultSet.class);
        when(rsEmpty.next()).thenReturn(false);
        when(psEmpty.executeQuery()).thenReturn(rsEmpty);

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        when(connection.prepareStatement(sqlCaptor.capture())).thenAnswer(inv -> {
            String sql = inv.getArgument(0);
            if (sql.contains("FROM all_tables")) return psTables;
            if (sql.contains("FROM all_objects")) return psFunctions;
            return psEmpty;
        });

        stubJdbcExecute(conn);
        List<DbTableMetadataDto> tables = strategy.listTables(conn, "QVDEV");

        // FUNCTION만 있으면 ALL_TAB_COMMENTS 쿼리는 실행되면 안 됨
        assertThat(tables).hasSize(1);
        assertThat(tables.get(0).getObjectType()).isEqualTo("FUNCTION");
        assertThat(sqlCaptor.getAllValues()).noneMatch(s -> s.contains("ALL_TAB_COMMENTS"));
    }

    // ── listColumns: LONG 순서 회귀 방어 ──

    @Test
    void listColumns_SQL_has_data_default_first_in_SELECT() throws Exception {
        DbSource conn = oracleConn();
        PreparedStatement ps = mock(PreparedStatement.class);
        ResultSet rs = mock(ResultSet.class);
        when(rs.next()).thenReturn(false);
        when(ps.executeQuery()).thenReturn(rs);
        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        when(connection.prepareStatement(sqlCaptor.capture())).thenReturn(ps);

        stubJdbcExecute(conn);

        strategy.listColumns(conn, "EMP", "QVDEV");

        // 첫 쿼리(all_tab_columns)에서 SELECT 직후 첫 컬럼이 data_default 여야 함 (LONG 안전 읽기).
        // 테이블 컬럼이 없으면 함수 컬럼 fallback이 추가로 실행됨 — 그건 별도 검증.
        String tableSql = sqlCaptor.getAllValues().stream()
                .filter(s -> s.contains("all_tab_columns") || s.contains("user_tab_columns"))
                .findFirst().orElseThrow();
        assertThat(tableSql).matches("(?s)\\s*SELECT\\s+data_default,.*");
        assertThat(tableSql).contains("FROM all_tab_columns WHERE owner = ? AND table_name = ?");
    }

    @Test
    void listColumns_reads_data_default_first_after_next() throws Exception {
        DbSource conn = oracleConn();
        PreparedStatement ps = mock(PreparedStatement.class);
        ResultSet rs = mock(ResultSet.class);
        when(rs.next()).thenReturn(true, false);
        when(rs.getString("data_default")).thenReturn("default_val");
        when(rs.getString("data_type")).thenReturn("VARCHAR2");
        when(rs.getString("column_name")).thenReturn("C1");
        when(rs.getString("nullable")).thenReturn("Y");
        when(rs.getInt("data_precision")).thenReturn(0);
        when(rs.getInt("data_scale")).thenReturn(0);
        when(rs.getInt("column_id")).thenReturn(1);
        when(rs.getInt("char_length")).thenReturn(100);
        when(rs.wasNull()).thenReturn(true, true, false, false); // precision/scale null, column_id/char_length present
        when(ps.executeQuery()).thenReturn(rs);
        when(connection.prepareStatement(anyString())).thenReturn(ps);

        stubJdbcExecute(conn);

        strategy.listColumns(conn, "T", "QVDEV");

        // LONG(`data_default`) 읽기가 다른 getString 호출들보다 먼저 수행되는지 InOrder 검증
        InOrder order = inOrder(rs);
        order.verify(rs).getString("data_default");
        order.verify(rs).getString("data_type");
        order.verify(rs).getString("column_name");
    }

    @Test
    void listColumns_without_schema_uses_user_tab_columns() throws Exception {
        DbSource conn = oracleConn();
        PreparedStatement ps = mock(PreparedStatement.class);
        ResultSet rs = mock(ResultSet.class);
        when(rs.next()).thenReturn(false);
        when(ps.executeQuery()).thenReturn(rs);
        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        when(connection.prepareStatement(sqlCaptor.capture())).thenReturn(ps);

        stubJdbcExecute(conn);

        strategy.listColumns(conn, "EMP", null);

        // 1차 쿼리는 user_tab_columns. 결과가 비어있어 함수 fallback(user_arguments)이 뒤에 더 실행됨.
        assertThat(sqlCaptor.getAllValues()).anyMatch(s -> s.contains("FROM user_tab_columns WHERE table_name = ?"));
        assertThat(sqlCaptor.getAllValues()).anyMatch(s -> s.contains("FROM user_arguments WHERE object_name = ?"));
    }

    @Test
    void listColumns_binds_mixed_case_table_name_as_given_before_folding_to_upper_case() throws Exception {
        DbSource conn = oracleConn();
        PreparedStatement ps = mock(PreparedStatement.class);
        ResultSet rs = mock(ResultSet.class);
        when(rs.next()).thenReturn(true, false);
        when(rs.getString("data_default")).thenReturn(null);
        when(rs.getString("column_name")).thenReturn("ID");
        when(rs.getString("data_type")).thenReturn("VARCHAR2");
        when(ps.executeQuery()).thenReturn(rs);
        when(connection.prepareStatement(anyString())).thenReturn(ps);

        stubJdbcExecute(conn);

        var columns = strategy.listColumns(conn, "Orders", "Sales");

        assertThat(columns).hasSize(1);
        InOrder order = inOrder(ps);
        order.verify(ps).setString(1, "Sales");
        order.verify(ps).setString(2, "Orders");
        order.verify(ps).executeQuery();
    }

    @Test
    void listColumns_folds_lower_case_name_to_upper_case_when_exact_name_finds_nothing() throws Exception {
        DbSource conn = oracleConn();
        PreparedStatement ps = mock(PreparedStatement.class);
        ResultSet rsEmpty = mock(ResultSet.class);
        when(rsEmpty.next()).thenReturn(false);
        ResultSet rsHit = mock(ResultSet.class);
        when(rsHit.next()).thenReturn(true, false);
        when(rsHit.getString("data_default")).thenReturn(null);
        when(rsHit.getString("column_name")).thenReturn("ID");
        when(rsHit.getString("data_type")).thenReturn("VARCHAR2");
        // 첫 조회(받은 이름 그대로)는 비고, 두 번째(대문자)가 행을 낸다.
        when(ps.executeQuery()).thenReturn(rsEmpty, rsHit);
        when(connection.prepareStatement(anyString())).thenReturn(ps);

        stubJdbcExecute(conn);

        var columns = strategy.listColumns(conn, "emp", null);

        assertThat(columns).hasSize(1);
        InOrder order = inOrder(ps);
        order.verify(ps).setString(1, "emp");
        order.verify(ps).setString(1, "EMP");
    }

    // ── buildOracleFullType ──

    @Test
    void buildOracleFullType_NUMBER_with_precision_and_scale() {
        assertThat(OracleIntrospectionStrategy.buildOracleFullType("NUMBER", 19, 2))
                .isEqualTo("NUMBER(19,2)");
    }

    @Test
    void buildOracleFullType_NUMBER_with_precision_only() {
        assertThat(OracleIntrospectionStrategy.buildOracleFullType("NUMBER", 10, 0))
                .isEqualTo("NUMBER(10)");
        assertThat(OracleIntrospectionStrategy.buildOracleFullType("NUMBER", 10, null))
                .isEqualTo("NUMBER(10)");
    }

    @Test
    void buildOracleFullType_passthrough_for_non_number() {
        assertThat(OracleIntrospectionStrategy.buildOracleFullType("VARCHAR2", 255, null))
                .isEqualTo("VARCHAR2");
    }

    @Test
    void buildOracleFullType_null_input() {
        assertThat(OracleIntrospectionStrategy.buildOracleFullType(null, 10, null)).isEqualTo("varchar");
    }

    // ── Helpers ──

    private DbSource oracleConn() {
        return DbSource.builder().id(1L).dbType(DbType.ORACLE).databaseName("SVC").build();
    }

    @SuppressWarnings("unchecked")
    private void stubJdbcExecute(DbSource conn) throws Exception {
        when(jdbcTemplateResolver.introspect(eq(conn), any())).thenAnswer(invocation -> {
            ConnectionCallback<Object> cb = invocation.getArgument(1);
            return cb.doInConnection(connection);
        });
    }
}
