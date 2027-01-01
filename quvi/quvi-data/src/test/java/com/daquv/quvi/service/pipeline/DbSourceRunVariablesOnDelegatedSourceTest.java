package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.service.sql.DesignatedOperator;
import com.daquv.quvi.service.sql.ExecutableSql;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.util.JsonMappers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — a Pipeline's DB source statement sent to a PROXY DB Source carries its run variables (the run
 * date and the cursor) as escaped string literals in that DB Source's dialect and no bind parameter; a value that
 * cannot be written safely fails the run instead of being sent; a direct connection keeps binding them.
 *
 * Rule: PX-I4
 */
class DbSourceRunVariablesOnDelegatedSourceTest {

    private static final String STATEMENT =
            "SELECT * FROM sales WHERE sale_date = ${date:yyyy-MM-dd:-1} AND updated_at > ${cursor}";

    private final PhysicalSqlGateway gateway = mock(PhysicalSqlGateway.class);
    private final SqlExecutor sqlExecutor = mock(SqlExecutor.class);
    private final DbSourceFetcher fetcher = new DbSourceFetcher(gateway, sqlExecutor, mock(DesignatedOperator.class),
            JsonMappers.DEFAULT);

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(fetcher, "maxRows", 100);
        when(gateway.unshaped(anyString(), any(DbSource.class), anyString(), any())).thenAnswer(inv -> {
            ExecutableSql sql = mock(ExecutableSql.class);
            when(sql.sql()).thenReturn(inv.getArgument(0));
            return sql;
        });
    }

    private static DbSource source(ConnectionType type, DbType dbType) {
        return DbSource.builder().id(7L).connectionType(type).dbType(dbType).build();
    }

    private ArgumentCaptor<String> statementSent(DbSource source, RunVariables vars) {
        fetcher.fetch(source, STATEMENT, vars, "admin1", 11L, (page, body) -> { });
        ArgumentCaptor<String> sent = ArgumentCaptor.forClass(String.class);
        verify(gateway).unshaped(sent.capture(), eq(source), anyString(), eq("admin1"));
        return sent;
    }

    private SqlExecutor.BoundedRead readSpec(DbSource source) {
        ArgumentCaptor<SqlExecutor.BoundedRead> spec = ArgumentCaptor.forClass(SqlExecutor.BoundedRead.class);
        verify(sqlExecutor).streamBounded(any(), eq(source), spec.capture(), anyString(), anyString(), any(), any());
        return spec.getValue();
    }

    @Test
    void proxyInlinesRunVariablesAsEscapedLiterals() {
        DbSource proxy = source(ConnectionType.PROXY, DbType.POSTGRESQL);

        String sent = statementSent(proxy, new RunVariables(LocalDate.of(2026, 12, 2), "2026-12-01 o'clock")).getValue();

        assertThat(sent).isEqualTo(
                "SELECT * FROM sales WHERE sale_date = '2026-12-01' AND updated_at > '2026-12-01 o''clock'");
        assertThat(readSpec(proxy).params()).isEmpty();
    }

    @Test
    void proxyRefusesARunVariableThatCannotBeWrittenSafely() {
        DbSource proxy = source(ConnectionType.PROXY, DbType.POSTGRESQL);
        RunVariables vars = new RunVariables(LocalDate.of(2026, 12, 2), "x\\' OR 1=1 --");

        assertThatThrownBy(() -> fetcher.fetch(proxy, STATEMENT, vars, "admin1", 11L, (page, body) -> { }))
                .isInstanceOf(PipelineRunFailure.class)
                .hasMessageContaining("실행 변수")
                .hasMessageNotContaining("OR 1=1");
        verify(sqlExecutor, never()).streamBounded(any(), any(), any(), anyString(), anyString(), any(), any());
    }

    @Test
    void directConnectionKeepsBindingRunVariables() {
        DbSource direct = source(ConnectionType.JDBC, DbType.POSTGRESQL);

        String sent = statementSent(direct, new RunVariables(LocalDate.of(2026, 12, 2), "2026-12-01")).getValue();

        assertThat(sent).isEqualTo("SELECT * FROM sales WHERE sale_date = ? AND updated_at > ?");
        assertThat(readSpec(direct).params()).containsExactly("2026-12-01", "2026-12-01");
    }
}
