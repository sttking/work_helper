package com.daquv.quvi.service.introspection;

import com.daquv.quvi.dto.introspection.DbColumnMetadataDto;
import com.daquv.quvi.dto.introspection.DbSchemaSummaryDto;
import com.daquv.quvi.dto.introspection.DbTableMetadataDto;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.exception.BusinessException;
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
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — {@link Db2IntrospectionStrategy} 가 jcc {@code DatabaseMetaData} 를 읽는 계약.
 *            (1) supportedTypes: DB2 단독. defaultSchema = null (기본 스키마는 접속 계정 이름이라 지어내지 않는다)
 *            (2) 스키마를 안 고르면 SYSCAT 등 시스템 스키마는 목록에서 빠지고 사용자 스키마만 남는다
 *            (3) 스키마 목록도 시스템 스키마를 세지 않는다
 *            (4) 스키마를 안 주고 컬럼을 읽을 때 같은 이름의 테이블이 소유자 둘 이상에 있으면 이어 붙이지 않고 거절한다
 *
 * <p>서버 없이 드라이버 응답 모양만 잠근다 — 실제 jcc·Db2 로는 붙어 본 적이 없다.
 */
@ExtendWith(MockitoExtension.class)
class Db2IntrospectionStrategyTest {

    @Mock
    private JdbcTemplateResolver jdbcTemplateResolver;
    @Mock
    private Connection connection;
    @Mock
    private DatabaseMetaData meta;

    private Db2IntrospectionStrategy strategy;

    @BeforeEach
    void setUp() {
        strategy = new Db2IntrospectionStrategy(jdbcTemplateResolver);
    }

    @Test
    void supportedTypes_is_DB2_only_and_default_schema_is_not_invented() {
        assertThat(strategy.supportedTypes()).containsExactly(DbType.DB2);
        assertThat(strategy.defaultSchema(conn())).isNull();
    }

    @Test
    void listTables_without_schema_hides_system_schemas() throws Exception {
        DbSource conn = conn();
        stubJdbcExecute(conn);
        // 건너뛴 행은 이름 칸을 읽지 않는다 — 순서 응답(thenReturn)으로 만들면 값이 한 칸씩 밀리므로 행 커서로 만든다.
        ResultSet rs = rows(
                new String[]{"SYSCAT", "TABLES", "VIEW"},
                new String[]{"DW", "SALES", "TABLE"},
                new String[]{"sysibm", "SYSDUMMY1", "VIEW"});
        when(meta.getTables(isNull(), isNull(), eq("%"), any(String[].class))).thenReturn(rs);

        List<DbTableMetadataDto> tables = strategy.listTables(conn, null);

        assertThat(tables).extracting(DbTableMetadataDto::getTableName).containsExactly("SALES");
    }

    @Test
    void listSchemas_does_not_count_system_schemas() throws Exception {
        DbSource conn = conn();
        stubJdbcExecute(conn);
        ResultSet rs = rows(
                new String[]{"SYSCAT", "TABLES", "VIEW"},
                new String[]{"DW", "SALES", "TABLE"},
                new String[]{"DW", "COSTS", "TABLE"});
        when(meta.getTables(isNull(), isNull(), eq("%"), any(String[].class))).thenReturn(rs);

        Optional<List<DbSchemaSummaryDto>> schemas = strategy.listSchemas(conn);

        assertThat(schemas).isPresent();
        assertThat(schemas.get()).extracting(DbSchemaSummaryDto::getSchemaName).containsExactly("DW");
        assertThat(schemas.get().get(0).getTableCount()).isEqualTo(2);
    }

    @Test
    void listColumns_without_schema_rejects_same_named_tables_of_several_owners() throws Exception {
        DbSource conn = conn();
        stubJdbcExecute(conn);
        ResultSet rs = columnRows("DW", "ORDERS", "ID", "DW", "ORDERS", "AMT", "MART", "ORDERS", "ID");
        when(meta.getColumns(isNull(), isNull(), eq("ORDERS"), eq("%"))).thenReturn(rs);

        assertThatThrownBy(() -> strategy.listColumns(conn, "ORDERS", null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("DW")
                .hasMessageContaining("MART");
    }

    @Test
    void listColumns_without_schema_ignores_system_schema_twin_and_keeps_the_user_table() throws Exception {
        DbSource conn = conn();
        stubJdbcExecute(conn);
        ResultSet rs = columnRows("SYSCAT", "ORDERS", "X", "DW", "ORDERS", "ID", "DW", "ORDERS", "AMT");
        when(meta.getColumns(isNull(), isNull(), eq("ORDERS"), eq("%"))).thenReturn(rs);

        List<DbColumnMetadataDto> columns = strategy.listColumns(conn, "ORDERS", null);

        assertThat(columns).extracting(DbColumnMetadataDto::getColumnName).containsExactly("ID", "AMT");
    }

    /** 행마다 {schema, table, column} 세 칸씩 이어 준 값으로 만드는 getColumns 응답. */
    private static ResultSet columnRows(String... flat) throws Exception {
        ResultSet rs = mock(ResultSet.class);
        AtomicInteger cursor = new AtomicInteger(-1);
        when(rs.next()).thenAnswer(inv -> cursor.incrementAndGet() < flat.length / 3);
        lenient().when(rs.getString("TABLE_SCHEM")).thenAnswer(inv -> flat[cursor.get() * 3]);
        lenient().when(rs.getString("TABLE_NAME")).thenAnswer(inv -> flat[cursor.get() * 3 + 1]);
        lenient().when(rs.getString("COLUMN_NAME")).thenAnswer(inv -> flat[cursor.get() * 3 + 2]);
        lenient().when(rs.getString("TYPE_NAME")).thenReturn("VARCHAR");
        return rs;
    }

    /** 행마다 {schema, table, type} 을 돌려주는 ResultSet. */
    private static ResultSet rows(String[]... rows) throws Exception {
        ResultSet rs = mock(ResultSet.class);
        AtomicInteger cursor = new AtomicInteger(-1);
        when(rs.next()).thenAnswer(inv -> cursor.incrementAndGet() < rows.length);
        // 호출자마다 읽는 칸이 달라 쓰이지 않는 칸이 생긴다.
        lenient().when(rs.getString("TABLE_SCHEM")).thenAnswer(inv -> rows[cursor.get()][0]);
        lenient().when(rs.getString("TABLE_NAME")).thenAnswer(inv -> rows[cursor.get()][1]);
        lenient().when(rs.getString("TABLE_TYPE")).thenAnswer(inv -> rows[cursor.get()][2]);
        return rs;
    }

    private static DbSource conn() {
        return DbSource.builder().id(1L).dbType(DbType.DB2).host("h").port(50000).databaseName("SAMPLE").build();
    }

    private void stubJdbcExecute(DbSource conn) throws Exception {
        when(jdbcTemplateResolver.introspect(eq(conn), any())).thenAnswer(invocation -> {
            ConnectionCallback<Object> cb = invocation.getArgument(1);
            return cb.doInConnection(connection);
        });
        when(connection.getMetaData()).thenReturn(meta);
    }
}
