package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NeutralType;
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

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.Timestamp;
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
 * invariant — a DB source statement's {@code ${cursor}} is bound with the cursor column's type (a number as a number, a
 * date or timestamp as a JDBC date or timestamp, a formatted date as its text in that format), and written into a URL or
 * an inline statement as text that keeps a timestamp's seconds. An empty cursor fails the run instead of being sent as
 * {@code ''} or NULL, which Oracle reads as NULL and so returns no rows from the first run on. Cursor values that do not
 * read as the column's type fail instead of one side being picked.
 * Rule: DP-I13
 */
class PipelineCursorRunVariableTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 2);
    private static final Column SEQ = Column.of("seq", NeutralType.BIGINT, null, null, null, null, null);
    private static final Column AT = Column.of("at", NeutralType.TIMESTAMP, null, null, null, null, null);
    private static final Column DAY_ISO = Column.of("day", NeutralType.DATE, null, null, null, null, null);
    private static final Column DAY_BASIC = Column.of("day", NeutralType.DATE, null, null, null, null, "yyyyMMdd");
    private static final Column AMOUNT = Column.of("amount", NeutralType.DECIMAL, null, 10, 2, null, null);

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

    private static DbSource source(ConnectionType type) {
        return DbSource.builder().id(7L).connectionType(type).dbType(DbType.POSTGRESQL).build();
    }

    private static RunVariables vars(Column c, String cursor) {
        return PipelineCursorStore.carry(new RunVariables(DAY, null), c, cursor);
    }

    private Object boundCursor(RunVariables vars) {
        DbSource direct = source(ConnectionType.JDBC);
        fetcher.fetch(direct, "SELECT * FROM src WHERE k > ${cursor}", vars, "admin1", 11L, (page, body) -> { });
        ArgumentCaptor<SqlExecutor.BoundedRead> spec = ArgumentCaptor.forClass(SqlExecutor.BoundedRead.class);
        verify(sqlExecutor).streamBounded(any(), eq(direct), spec.capture(), anyString(), anyString(), any(), any());
        return spec.getValue().params().get(0);
    }

    @Test
    void aBigintCursorIsBoundAsANumber() {
        assertThat(boundCursor(vars(SEQ, "42"))).isEqualTo(42L);
    }

    @Test
    void aDecimalCursorIsBoundAsADecimal() {
        assertThat(boundCursor(vars(AMOUNT, "12.50"))).isEqualTo(new BigDecimal("12.50"));
    }

    @Test
    void aTimestampCursorIsBoundAsATimestampAndWrittenWithItsSeconds() {
        RunVariables v = vars(AT, "2026-12-01T10:00:00");

        assertThat(v.fill("since=${cursor}")).isEqualTo("since=2026-12-01T10:00:00");
        assertThat(boundCursor(v)).isEqualTo(Timestamp.valueOf("2026-12-01 10:00:00"));
    }

    @Test
    void aDateCursorIsBoundAsADate() {
        assertThat(boundCursor(vars(DAY_ISO, "2026-12-01"))).isEqualTo(Date.valueOf("2026-12-01"));
    }

    @Test
    void aFormattedDateCursorGoesToTheSourceAsTextInThatFormat() {
        RunVariables v = vars(DAY_BASIC, "2026-12-01");

        assertThat(v.fill("since=${cursor}")).isEqualTo("since=20261201");
        assertThat(boundCursor(v)).isEqualTo("20261201");
    }

    @Test
    void anEmptyCursorFailsTheRunOnADirectConnectionAndOnAProxy() {
        for (ConnectionType type : new ConnectionType[]{ConnectionType.JDBC, ConnectionType.PROXY}) {
            DbSource source = source(type);
            assertThatThrownBy(() -> fetcher.fetch(source, "SELECT * FROM src WHERE k > ${cursor}", vars(SEQ, null),
                    "admin1", 11L, (page, body) -> { }))
                    .as("%s", type)
                    .isInstanceOf(PipelineRunFailure.class)
                    .hasMessageContaining("${cursor}");
        }
        verify(sqlExecutor, never()).streamBounded(any(), any(), any(), anyString(), anyString(), any(), any());
    }

    @Test
    void aStatementWithoutTheCursorRunsWithAnEmptyCursor() {
        DbSource direct = source(ConnectionType.JDBC);

        fetcher.fetch(direct, "SELECT * FROM src", vars(SEQ, null), "admin1", 11L, (page, body) -> { });

        verify(sqlExecutor).streamBounded(any(), eq(direct), any(), anyString(), anyString(), any(), any());
    }

    @Test
    void aPersonsInitialCursorReadsInTheColumnFormatOrIso() {
        assertThat(PipelineCursorStore.normalized(DAY_BASIC, "20261201")).isEqualTo("2026-12-01");
        assertThat(PipelineCursorStore.normalized(DAY_BASIC, "2026-12-01")).isEqualTo("2026-12-01");
        assertThat(PipelineCursorStore.normalized(AT, "2026-12-01 10:00")).isEqualTo("2026-12-01T10:00:00");
    }

    @Test
    void comparingWithAValueThatDoesNotReadAsTheColumnTypeFails() {
        assertThatThrownBy(() -> PipelineCursorStore.larger(DAY_BASIC, "2026-12-01", "not-a-day"))
                .isInstanceOf(PipelineRunFailure.class)
                .hasMessageContaining("'day'")
                .hasMessageNotContaining("not-a-day");
        assertThat(PipelineCursorStore.larger(SEQ, "9", "10")).isEqualTo("10");
    }

    @Test
    void aTargetsLargestValueReadsInTheStoredShape() {
        assertThat(PipelineCursorStore.fromTarget(Timestamp.valueOf("2026-12-01 10:00:00"))).contains("2026-12-01T10:00:00");
        // Oracle 의 DATE 는 MAX 가 Timestamp 로 온다 — 날짜 칸의 cursor 와 견줄 수 있어야 한다.
        String oracleDate = PipelineCursorStore.fromTarget(Timestamp.valueOf("2026-12-03 00:00:00")).orElseThrow();
        assertThat(PipelineCursorStore.larger(DAY_ISO, "2026-12-02", oracleDate)).isEqualTo(oracleDate);
        assertThat(PipelineCursorStore.fromTarget(new BigDecimal("42.000"))).contains("42");
    }
}
