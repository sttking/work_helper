package com.daquv.quvi.service.introspection;

import com.daquv.quvi.dto.introspection.DbColumnMetadataDto;
import com.daquv.quvi.dto.introspection.DbTableMetadataDto;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.service.sql.JdbcTemplateResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.ConnectionCallback;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.Types;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — {@link SybaseIntrospectionStrategy} 가 jConnect {@code DatabaseMetaData} 를 읽는 계약.
 *            (1) supportedTypes: SYBASE·SAP_IQ. defaultSchema = null (소유자 미한정)
 *            (2) 이름 인자는 LIKE 패턴이라 {@code _} 를 이스케이프하고, 받은 행을 이름으로 다시 거른다
 *            (3) COLUMN_SIZE 는 문자형이면 길이, 수치형이면 정밀도 칸에 싣는다
 *
 * <p>서버 없이 드라이버 응답 모양만 잠근다 — 실제 jConnect·서버로는 붙어 본 적이 없다.
 */
@ExtendWith(MockitoExtension.class)
class SybaseIntrospectionStrategyTest {

    @Mock
    private JdbcTemplateResolver jdbcTemplateResolver;
    @Mock
    private Connection connection;
    @Mock
    private DatabaseMetaData meta;

    private SybaseIntrospectionStrategy strategy;

    @BeforeEach
    void setUp() {
        strategy = new SybaseIntrospectionStrategy(jdbcTemplateResolver);
    }

    @Test
    void supportedTypes_are_SYBASE_and_SAP_IQ() {
        assertThat(strategy.supportedTypes()).containsExactlyInAnyOrder(DbType.SYBASE, DbType.SAP_IQ);
        assertThat(strategy.defaultSchema(conn())).isNull();
    }

    @Test
    void listTables_escapes_owner_pattern_and_drops_rows_of_other_owners() throws Exception {
        DbSource conn = conn();
        stubJdbcExecute(conn);
        when(meta.getSearchStringEscape()).thenReturn("\\");
        ResultSet rs = mock(ResultSet.class);
        when(rs.next()).thenReturn(true, true, false);
        // 두 번째 행은 `_` 와일드카드가 끌고 온 다른 소유자다.
        when(rs.getString("TABLE_SCHEM")).thenReturn("dw_ops", "dwXops");
        when(rs.getString("TABLE_NAME")).thenReturn("SALES");
        when(rs.getString("TABLE_TYPE")).thenReturn("VIEW");
        when(rs.getString("REMARKS")).thenReturn(" ");
        when(meta.getTables(isNull(), eq("dw\\_ops"), eq("%"), any(String[].class))).thenReturn(rs);

        List<DbTableMetadataDto> tables = strategy.listTables(conn, "dw_ops");

        assertThat(tables).hasSize(1);
        DbTableMetadataDto t = tables.get(0);
        assertThat(t.getTableName()).isEqualTo("SALES");
        assertThat(t.getTableSchema()).isEqualTo("dw_ops");
        assertThat(t.getObjectType()).isEqualTo(DbObjectType.VIEW);
        assertThat(t.getComment()).isNull();
    }

    @Test
    void listColumns_splits_column_size_by_type_and_filters_by_exact_table() throws Exception {
        DbSource conn = conn();
        stubJdbcExecute(conn);
        when(meta.getSearchStringEscape()).thenReturn("\\");
        ResultSet rs = mock(ResultSet.class);
        when(rs.next()).thenReturn(true, true, true, false);
        when(rs.getString("TABLE_NAME")).thenReturn("CUST_M", "CUST_M", "CUSTXM");
        when(rs.getString("TABLE_SCHEM")).thenReturn(null, null, null);
        when(rs.getString("COLUMN_NAME")).thenReturn("CUST_NM", "AMT");
        when(rs.getString("TYPE_NAME")).thenReturn("varchar", "numeric");
        when(rs.getInt("DATA_TYPE")).thenReturn(Types.VARCHAR, Types.NUMERIC);
        when(rs.getInt("COLUMN_SIZE")).thenReturn(40, 18);
        when(rs.getInt("DECIMAL_DIGITS")).thenReturn(0, 2);
        when(rs.getInt("ORDINAL_POSITION")).thenReturn(1, 2);
        when(rs.getString("IS_NULLABLE")).thenReturn("NO", "YES");
        when(rs.getString("REMARKS")).thenReturn("고객명", null);
        when(rs.getString("COLUMN_DEF")).thenReturn(null, "0");
        when(meta.getColumns(isNull(), isNull(), eq("CUST\\_M"), eq("%"))).thenReturn(rs);

        List<DbColumnMetadataDto> cols = strategy.listColumns(conn, "CUST_M", null);

        assertThat(cols).extracting(DbColumnMetadataDto::getColumnName).containsExactly("CUST_NM", "AMT");
        DbColumnMetadataDto name = cols.get(0);
        assertThat(name.getCharacterMaxLength()).isEqualTo(40);
        assertThat(name.getNumericPrecision()).isNull();
        assertThat(name.getIsNullable()).isFalse();
        assertThat(name.getComment()).isEqualTo("고객명");
        DbColumnMetadataDto amt = cols.get(1);
        assertThat(amt.getCharacterMaxLength()).isNull();
        assertThat(amt.getNumericPrecision()).isEqualTo(18);
        assertThat(amt.getNumericScale()).isEqualTo(2);
    }

    private static DbSource conn() {
        return DbSource.builder().id(1L).dbType(DbType.SYBASE).host("h").port(5000).databaseName("dw").build();
    }

    private void stubJdbcExecute(DbSource conn) throws Exception {
        when(jdbcTemplateResolver.introspect(eq(conn), any())).thenAnswer(invocation -> {
            ConnectionCallback<Object> cb = invocation.getArgument(1);
            return cb.doInConnection(connection);
        });
        when(connection.getMetaData()).thenReturn(meta);
    }
}
