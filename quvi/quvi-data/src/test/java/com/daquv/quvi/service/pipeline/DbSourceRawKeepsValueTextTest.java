package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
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
import org.springframework.test.util.ReflectionTestUtils;

import javax.sql.rowset.serial.SerialBlob;
import javax.sql.rowset.serial.SerialClob;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — a DB source's rows are kept as the source's text: a large-text value the driver hands as a LOB
 * handle is kept as its text, and a binary value, which has no text form, fails the fetch instead of being kept as the
 * driver object's name.
 *
 * Rule: DP-I6
 */
class DbSourceRawKeepsValueTextTest {

    private final PhysicalSqlGateway gateway = mock(PhysicalSqlGateway.class);
    private final SqlExecutor sqlExecutor = mock(SqlExecutor.class);
    private final DbSourceFetcher fetcher = new DbSourceFetcher(gateway, sqlExecutor, mock(DesignatedOperator.class),
            JsonMappers.DEFAULT);
    private final DbSource source = DbSource.builder().id(7L).connectionType(ConnectionType.JDBC)
            .dbType(DbType.ORACLE).build();
    private final RunVariables vars = new RunVariables(LocalDate.of(2026, 12, 2), null);

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(fetcher, "maxRows", 100);
        when(gateway.unshaped(anyString(), any(DbSource.class), anyString(), any()))
                .thenReturn(mock(ExecutableSql.class));
    }

    private void sourceReturns(ColumnHeader column, Object value) {
        doAnswer(inv -> {
            SqlExecutor.RowBatchHandler handler = inv.getArgument(5);
            handler.onHeader(List.of(new ColumnHeader("ID", ColumnType.INTEGER), column));
            List<Object[]> batch = new ArrayList<>();
            batch.add(new Object[]{1, value});
            handler.onBatch(batch);
            return false;
        }).when(sqlExecutor).streamBounded(any(), any(), any(), anyString(), anyString(), any(), any());
    }

    @Test
    void aLargeTextValueIsKeptAsItsText() throws Exception {
        sourceReturns(new ColumnHeader("MEMO", ColumnType.CLOB), new SerialClob("긴 메모\n두 줄".toCharArray()));
        List<String> pages = new ArrayList<>();

        fetcher.fetch(source, "SELECT id, memo FROM notes", vars, "admin1", 11L, (page, body) -> pages.add(body));

        assertThat(pages).containsExactly("{\"id\":1,\"memo\":\"긴 메모\\n두 줄\"}\n");
    }

    @Test
    void aBinaryValueFailsTheFetchInsteadOfKeepingTheObjectName() throws Exception {
        for (Object binary : List.of(new byte[]{1, 2, 3}, new SerialBlob(new byte[]{1, 2, 3}))) {
            sourceReturns(new ColumnHeader("PHOTO", ColumnType.BLOB), binary);
            List<String> pages = new ArrayList<>();

            assertThatThrownBy(() -> fetcher.fetch(source, "SELECT id, photo FROM notes", vars, "admin1", 11L,
                    (page, body) -> pages.add(body)))
                    .isInstanceOf(PipelineRunFailure.class)
                    .hasMessageContaining("photo");
            assertThat(pages).isEmpty();
        }
    }
}
