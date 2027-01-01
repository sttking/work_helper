package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.service.queryguard.gate.QueryGuardGateService;
import com.daquv.quvi.service.queryguard.gate.QueryGuardGateService.QueryGuardGateDecision;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — Pipeline 이 대상의 Pipeline Object 를 훑는 읽기(Stream 의 cursor 칸의 가장 큰 값, replay 가 보는 뒤 실행의 가장 작은
 * cursor 값, Pipeline Object 의 행 수)도
 * 고객 DB 로 나가기 전에 그 대상 DB Source 의 Query Guard 판정을 받는다. 막히면 대상으로 나가지 않고 Query Guard 의 사유로 실패한다.
 *
 * Rule: YJ-Q029
 */
class PipelineTargetReadQueryGuardTest {

    private static final String SAVED_BY = "admin1";
    private static final DbSource TARGET = DbSource.builder().id(5L).dbType(DbType.POSTGRESQL).build();

    private final PhysicalSqlGateway gateway = mock(PhysicalSqlGateway.class);
    private final SqlExecutor sqlExecutor = mock(SqlExecutor.class);
    private final QueryGuardGateService gate = mock(QueryGuardGateService.class);
    private final TargetTableReader reader = new TargetTableReader(gateway, sqlExecutor);

    @BeforeEach
    void setUp() {
        reader.setQueryGuardGate(gate);
        when(gateway.unshaped(anyString(), same(TARGET), anyString(), eq(SAVED_BY)))
                .thenAnswer(inv -> ExecutableSqlFixtures.of(inv.getArgument(0)));
    }

    @Test
    void aBlockedJudgementKeepsTheCursorReadOffTheTarget() {
        when(gate.evaluate(contains("MAX"), same(TARGET), eq(SAVED_BY), any()))
                .thenReturn(QueryGuardGateDecision.blocked("heavy", 10L));

        assertThatThrownBy(() -> reader.largest(TARGET, TargetDialect.POSTGRESQL, "demo", "sales", "loaded_at", SAVED_BY, 11L))
                .isInstanceOf(PipelineRunFailure.class)
                .hasMessageContaining("Query Guard");
        verifyNoInteractions(sqlExecutor);
    }

    @Test
    void aPassingJudgementReadsTheCursorOnTheJudgedTarget() {
        when(gate.evaluate(contains("MAX"), same(TARGET), eq(SAVED_BY), any()))
                .thenReturn(QueryGuardGateDecision.skipped("Query Guard disabled for connection"));
        when(sqlExecutor.execute(any(), same(TARGET), any(), eq(SAVED_BY), any())).thenReturn(new SqlResult(
                List.of(new ColumnHeader("max", ColumnType.DECIMAL)),
                List.<Object[]>of(new Object[]{new BigDecimal("42.500")})));

        assertThat(reader.largest(TARGET, TargetDialect.POSTGRESQL, "demo", "sales", "loaded_at", SAVED_BY, 11L)).contains("42.5");
    }

    @Test
    void aBlockedJudgementKeepsTheCursorSpanReadOffTheTarget() {
        when(gate.evaluate(contains("MIN"), same(TARGET), eq(SAVED_BY), any()))
                .thenReturn(QueryGuardGateDecision.blocked("heavy", 10L));

        assertThatThrownBy(() -> reader.cursorSpans(TARGET, TargetDialect.POSTGRESQL, "demo", "sales", "loaded_at",
                SAVED_BY, 11L))
                .isInstanceOf(PipelineRunFailure.class)
                .hasMessageContaining("Query Guard");
        verifyNoInteractions(sqlExecutor);
    }

    @Test
    void aPassingJudgementReadsTheCursorSpanOfEachRun() {
        when(gate.evaluate(contains("MIN"), same(TARGET), eq(SAVED_BY), any()))
                .thenReturn(QueryGuardGateDecision.skipped("Query Guard disabled for connection"));
        when(sqlExecutor.execute(any(), same(TARGET), any(), eq(SAVED_BY), any())).thenReturn(new SqlResult(
                List.of(new ColumnHeader("quvi_run_id", ColumnType.DECIMAL), new ColumnHeader("min", ColumnType.DECIMAL),
                        new ColumnHeader("max", ColumnType.DECIMAL)),
                List.<Object[]>of(new Object[]{new BigDecimal("8"), new BigDecimal("42.500"), new BigDecimal("50")},
                        new Object[]{new BigDecimal("9"), null, null})));

        assertThat(reader.cursorSpans(TARGET, TargetDialect.POSTGRESQL, "demo", "sales", "loaded_at", SAVED_BY, 11L))
                .isEqualTo(Map.of(8L, new TargetTableReader.CursorSpan("42.5", "50")));
    }

    @Test
    void aBlockedJudgementKeepsTheRowCountOffTheTarget() {
        when(gate.evaluate(contains("COUNT"), same(TARGET), eq(SAVED_BY), any()))
                .thenReturn(QueryGuardGateDecision.blocked("heavy", 10L));

        assertThatThrownBy(() -> reader.rows(TARGET, TargetDialect.POSTGRESQL, "demo", "sales", SAVED_BY))
                .isInstanceOf(PipelineRunFailure.class)
                .hasMessageContaining("Query Guard");
        verifyNoInteractions(sqlExecutor);
    }
}
