package com.daquv.quvi.service.dbbrowse;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.fixture.BeanProviders;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.document.DocumentFunctionRunner;
import com.daquv.quvi.service.federation.FederationQueryExecutor;
import com.daquv.quvi.service.federation.FederationSubstrate;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.sl.SqlSourceRouter;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.universe.UniverseSourceViewService;
import com.daquv.quvi.service.queryguard.gate.QueryGuardGateService;
import com.daquv.quvi.service.queryguard.gate.similarity.Neighbor;
import com.daquv.quvi.service.sql.StatementCancelBinding;
import com.daquv.quvi.util.CancelScope;
import org.junit.jupiter.api.Test;

import java.sql.SQLTimeoutException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 질의 agent 밖에서 agent 가 쓴 문장(agent·MCP 의 ExecuteSql, MakeDataResponse 의 SQL 표)도 고객 DB 로
 * 나가기 전에 Query Guard 판정을 받는다. 막는 판정이면 DB 에 닿지 않고, 통과한 문장은 첫 page 의 실행 시간만 실측으로 남는다 —
 * 이어 읽기는 다시 판정받지만 창을 씌운 재실행 시간은 그 문장의 비용이 아니다. 막는 판정의 거절은 바로 실행에서도 보관(load)
 * 에서도 이 DB Source 에서 통과한 가장 가까운 안전 SQL 을 함께 싣는다. Guard Rule 이 막은 거절은 시간 초과 예측이 아니다 —
 * 바로 실행에서도 보관에서도 규칙 거절 code 로, 어긴 규칙의 사유만 근거로 싣고 좁히기 권고와 안전 SQL 은 싣지 않는다. 상한이 끊은 실행은 느림 실측으로 남지만 turn 의 중지가
 * 끊은 실행은 남지 않는다 — 끊은 쪽이 우리이므로 그 문장은 pool 밖에 둔다.
 *
 * 행 상한을 SQL 에 넣는 transport 에서는 상한을 두른, 실제로 DB 에 닿는 문장이 판정과 실행에 같은 글자로 간다.
 *
 * Rule: YJ-Q005, YJ-Q020, YJ-Q029, YJ-Q041, YJ-Q049
 */
class AgentSqlQueryGuardTest {

    private static final String USER = "u-operator";
    private static final String SQL = "SELECT n FROM t";
    private static final DbSource CONNECTION = DbSource.builder()
            .id(7L).dbType(DbType.POSTGRESQL).databaseName("db").build();
    private static final String RULE_MESSAGE = "Guard Rule no-full-scan: table T is read without WHERE. Add a condition.";
    private static final Neighbor NEAREST_SAFE = new Neighbor(3L, "SELECT n FROM t WHERE d = DATE '2026-11-01'", 0.82);

    private final List<String> sent = new ArrayList<>();
    private final List<String> executed = new ArrayList<>();
    private boolean failing;
    private boolean cutByDriver;
    private final QueryGuardGateService gate = mock(QueryGuardGateService.class);
    private final FederationQueryExecutor federation = mock(FederationQueryExecutor.class);
    private final AgentSqlService agentSql = new AgentSqlService(browse(), mock(SettingService.class),
            BeanProviders.of(gate), federation, mock(FederationSubstrate.class), mock(SqlSourceRouter.class),
            mock(ReverseCodeMappingApplier.class), mock(AccessShapingService.class), mock(DocumentFunctionRunner.class),
            BeanProviders.absent(), 30, Clock.systemUTC());

    @Test
    void aBlockedStatementNeverReachesTheDatabase() {
        when(gate.evaluate(anyString(), any(), anyString(), any())).thenReturn(decision(true));

        assertThatThrownBy(() -> agentSql.read(statement(), 0, 100, false))
                .isInstanceOfSatisfying(AgentSqlService.Refusal.class,
                        r -> assertThat(r.code()).isEqualTo(AgentSqlService.PREDICTED_TIMEOUT));
        assertThat(sent).isEmpty();
        verify(gate).evaluate(eq(SQL), eq(CONNECTION), eq(USER), any());
    }

    @Test
    void aBlockCarriesTheNearestSafeSqlOnThisDbSource() {
        when(gate.evaluate(anyString(), any(), anyString(), any())).thenReturn(decision(true, NEAREST_SAFE));

        assertThatThrownBy(() -> agentSql.read(statement(), 0, 100, false))
                .isInstanceOfSatisfying(AgentSqlService.Refusal.class, r -> {
                    assertThat(r.code()).isEqualTo(AgentSqlService.PREDICTED_TIMEOUT);
                    assertThat(r.getMessage()).contains("test").contains(NEAREST_SAFE.safeSql());
                });
        assertThat(sent).isEmpty();
    }

    @Test
    void aBlockedLoadCarriesTheNearestSafeSqlToo() {
        when(federation.extractAndLoad(any(), any(), any(), any(), any(), any(), any(), any()))
                .thenThrow(new FederationQueryExecutor.FederationException(decision(true, NEAREST_SAFE)));
        AgentSqlService.Statement load = statement().inScope(AgentSqlService.sessionScope("quvibot", "s-1"), true,
                8000);

        assertThatThrownBy(() -> agentSql.read(load, 0, 100, false))
                .isInstanceOfSatisfying(AgentSqlService.Refusal.class, r -> {
                    assertThat(r.code()).isEqualTo(AgentSqlService.PREDICTED_TIMEOUT);
                    assertThat(r.getMessage()).contains(NEAREST_SAFE.safeSql());
                });
    }

    @Test
    void aGuardRuleRefusalIsAnsweredAsARuleRefusalNotAPredictedTimeout() {
        when(gate.evaluate(anyString(), any(), anyString(), any())).thenReturn(ruleRefusal());
        when(federation.extractAndLoad(any(), any(), any(), any(), any(), any(), any(), any()))
                .thenThrow(new FederationQueryExecutor.FederationException(ruleRefusal()));
        AgentSqlService.Statement load = statement().inScope(AgentSqlService.sessionScope("quvibot", "s-1"), true,
                8000);

        for (AgentSqlService.Statement s : List.of(statement(), load)) {
            assertThatThrownBy(() -> agentSql.read(s, 0, 100, false))
                    .isInstanceOfSatisfying(AgentSqlService.Refusal.class, r -> {
                        assertThat(r.code()).isEqualTo(AgentSqlService.GUARD_RULE_REFUSED);
                        assertThat(r.getMessage()).contains(RULE_MESSAGE)
                                .doesNotContain(NEAREST_SAFE.safeSql(), "집계");
                    });
        }
        assertThat(sent).isEmpty();
    }

    @Test
    void onlyTheFirstPageIsMeasuredAndEveryPageIsJudged() {
        when(gate.evaluate(anyString(), any(), anyString(), any())).thenReturn(decision(false));

        agentSql.read(statement(), 0, 100, false);
        agentSql.read(statement(), 100, 100, false);

        assertThat(sent).hasSize(2);
        verify(gate, times(2)).evaluate(eq(SQL), eq(CONNECTION), eq(USER), any());
        verify(gate, times(1)).recordActualOutcome(eq(7L), eq(false), any());
    }

    @Test
    void aStatementOnARowCappedTransportIsJudgedAsTheCappedStatementThatRuns() {
        DbSource proxy = DbSource.builder().id(7L).dbType(DbType.POSTGRESQL).databaseName("db")
                .connectionType(ConnectionType.PROXY).build();
        List<String> judged = new ArrayList<>();
        when(gate.evaluate(anyString(), any(), anyString(), any())).thenAnswer(inv -> {
            judged.add(inv.getArgument(0));
            return decision(false);
        });

        agentSql.read(AgentSqlService.Statement.of(proxy, USER, null, SQL), 0, 100, false);
        agentSql.read(AgentSqlService.Statement.of(proxy, USER, null, SQL), 100, 100, false);

        assertThat(executed).hasSize(2).allSatisfy(sql -> assertThat(sql).contains(SQL).isNotEqualTo(SQL));
        assertThat(judged).containsExactlyElementsOf(executed);
    }

    @Test
    void aStatementOnADriverCappedTransportIsJudgedAsWritten() {
        List<String> judged = new ArrayList<>();
        when(gate.evaluate(anyString(), any(), anyString(), any())).thenAnswer(inv -> {
            judged.add(inv.getArgument(0));
            return decision(false);
        });

        agentSql.read(statement(), 0, 100, false);

        assertThat(judged).containsExactly(SQL);
        assertThat(executed).containsExactly(SQL);
    }

    @Test
    void aFailureThatIsNotATimeoutLeavesNoMeasurement() {
        when(gate.evaluate(anyString(), any(), anyString(), any())).thenReturn(decision(false));
        failing = true;

        assertThatThrownBy(() -> agentSql.read(statement(), 0, 100, false)).isInstanceOf(RuntimeException.class);
        verify(gate, never()).recordActualOutcome(any(), anyBoolean(), any());
    }

    @Test
    void aCutByTheCapIsKeptAsATimeoutObservation() {
        when(gate.evaluate(anyString(), any(), anyString(), any())).thenReturn(decision(false));
        cutByDriver = true;

        assertThatThrownBy(() -> agentSql.read(statement(), 0, 100, false)).isInstanceOf(RuntimeException.class);
        verify(gate).recordActualOutcome(eq(7L), eq(true), any());
    }

    @Test
    void aCutByTheTurnStopLeavesNoMeasurement() {
        when(gate.evaluate(anyString(), any(), anyString(), any())).thenReturn(decision(false));
        cutByDriver = true;
        CancelScope turn = new CancelScope();
        turn.cancel();

        try (CancelScope.Registration bound = StatementCancelBinding.bind(turn)) {
            assertThatThrownBy(() -> agentSql.read(statement(), 0, 100, false)).isInstanceOf(RuntimeException.class);
        }
        verify(gate, never()).recordActualOutcome(any(), anyBoolean(), any());
    }

    private static AgentSqlService.Statement statement() {
        return AgentSqlService.Statement.of(CONNECTION, USER, null, SQL);
    }

    private static QueryGuardGateService.QueryGuardGateDecision decision(boolean block, Neighbor... neighbors) {
        return QueryGuardGateService.QueryGuardGateDecision.builder()
                .skipped(false)
                .similarityBlock(block)
                .rationale(List.of("test"))
                .neighbors(List.of(neighbors))
                .sqlId(7L)
                .build();
    }

    private static QueryGuardGateService.QueryGuardGateDecision ruleRefusal() {
        return QueryGuardGateService.QueryGuardGateDecision.builder()
                .skipped(false)
                .rationale(List.of(RULE_MESSAGE))
                .neighbors(List.of(NEAREST_SAFE))
                .ruleViolation(RULE_MESSAGE)
                .build();
    }

    private DbBrowseService browse() {
        SemanticSqlGateway semantic = mock(SemanticSqlGateway.class);
        when(semantic.rewrite(any())).thenReturn(ExecutableSqlFixtures.rewritten(SQL));
        when(semantic.toExecutable(any(), any())).thenReturn(ExecutableSqlFixtures.executable(SQL));
        when(semantic.resolveVersionId(any())).thenReturn(1L);

        SqlExecutor executor = mock(SqlExecutor.class);
        when(executor.streamBounded(any(), any(), any(), anyString(), anyString(), any(), any())).thenAnswer(inv -> {
            if (cutByDriver) {
                throw new IllegalStateException("statement cut", new SQLTimeoutException("canceling statement", "57014"));
            }
            if (failing) {
                throw new IllegalStateException("column \"nn\" does not exist");
            }
            sent.add(SQL);
            executed.add(inv.getArgument(0).toString());
            SqlExecutor.RowBatchHandler sink = inv.getArgument(5);
            sink.onHeader(List.of(new ColumnHeader("n", ColumnType.INTEGER)));
            sink.onBatch(new ArrayList<>(List.<Object[]>of(new Object[] {1})));
            return false;
        });

        AccessShapingService shaping = mock(AccessShapingService.class);
        when(shaping.shaperForConnection(any(), anyString())).thenReturn(Optional.empty());

        return new DbBrowseService(mock(DbSourceService.class), mock(UniverseSourceViewService.class),
                mock(SettingService.class), mock(InformationSchemaService.class), executor,
                semantic, mock(PhysicalSqlGateway.class), mock(TableRemarkService.class), shaping,
                mock(ReverseCodeMappingApplier.class));
    }
}
