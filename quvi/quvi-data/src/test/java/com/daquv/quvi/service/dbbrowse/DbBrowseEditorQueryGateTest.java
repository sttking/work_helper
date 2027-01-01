package com.daquv.quvi.service.dbbrowse;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.universe.UniverseSourceViewService;
import com.daquv.quvi.service.queryguard.gate.QueryGuardGateService;
import com.daquv.quvi.service.queryguard.gate.QueryGuardGateService.QueryGuardGateDecision;
import com.daquv.quvi.service.queryguard.gate.similarity.Neighbor;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — chat 화면의 SQL 편집기가 사람이 쓴 문장을 고객 DB 로 보내기 전에, 그 문장이 실제로 돌 DB Source 로 Query Guard
 * 판정을 받는다. 막히면 DB 로 나가지 않는다. 행 상한은 돌려줄 행 수만 묶고 DB 를 얼마나 붙잡는지는 묶지 않는다. 저장된 문장을 다시
 * 읽는 것도 실행이라 같은 판정을 받되, 판정하는 것은 page 창을 씌운 문장이 아니라 저장된 원문이다.
 *
 * Rule: YJ-Q029
 */
class DbBrowseEditorQueryGateTest {

    private static final String SQL = "SELECT * FROM orders";
    private static final DbSource CONNECTION = DbSource.builder()
            .id(7L).dbType(DbType.POSTGRESQL).databaseName("db").build();

    @Test
    void aBlockedJudgementKeepsTheEditorsStatementOffTheCustomerDb() {
        AtomicReference<String> executed = new AtomicReference<>();
        DbBrowseService service = service(executed, QueryGuardGateDecision.blocked("heavy", CONNECTION.getId()));

        assertThatThrownBy(() -> service.query("user", null, SQL, 100)).isInstanceOf(BusinessException.class);
        assertThat(executed.get()).isNull();
    }

    @Test
    void aBlockedEditorStatementCarriesTheNearestSafeFormsTheGateReturned() {
        QueryGuardGateDecision blocked = QueryGuardGateDecision.builder()
                .skipped(false).similarityBlock(true).probability(0.9).rationale(List.of("slow"))
                .neighbors(List.of(new Neighbor(1L, "SELECT id FROM orders WHERE id = 1", 0.8)))
                .build();
        DbBrowseService service = service(new AtomicReference<>(), blocked);

        assertThatThrownBy(() -> service.query("user", null, SQL, 100))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("SELECT id FROM orders WHERE id = 1");
    }

    @Test
    void aPassingJudgementLetsTheStatementRunOnTheJudgedSource() {
        AtomicReference<String> executed = new AtomicReference<>();
        DbBrowseService service = service(executed, QueryGuardGateDecision.skipped("Query Guard disabled for connection"));

        service.query("user", null, SQL, 100);

        assertThat(executed.get()).contains(SQL);
    }

    @Test
    void aStoredStatementIsJudgedOnItsOwnTextNotOnThePageWindowAroundIt() {
        AtomicReference<String> executed = new AtomicReference<>();
        List<String> judged = new ArrayList<>();
        DbBrowseService service = service(executed, QueryGuardGateDecision.skipped("Query Guard disabled for connection"),
                judged);

        service.prepareStoredStatement(CONNECTION, "user", SQL, null, false).read(3, 10, NO_ROWS);

        assertThat(judged).containsExactly(SQL);
        assertThat(executed.get()).contains(SQL).isNotEqualTo(SQL);
    }

    @Test
    void aBlockedJudgementKeepsAStoredStatementOffTheCustomerDbBeforeAnyRowIsAsked() {
        AtomicReference<String> executed = new AtomicReference<>();
        DbBrowseService service = service(executed, QueryGuardGateDecision.blocked("heavy", CONNECTION.getId()));

        assertThatThrownBy(() -> service.prepareStoredStatement(CONNECTION, "user", SQL, null, false))
                .isInstanceOf(BusinessException.class);
        assertThat(executed.get()).isNull();
    }

    private static final SqlExecutor.RowBatchHandler NO_ROWS = new SqlExecutor.RowBatchHandler() {
        @Override
        public void onHeader(List<ColumnHeader> columns) {
        }

        @Override
        public void onBatch(List<Object[]> batch) {
        }
    };

    private static DbBrowseService service(AtomicReference<String> executed, QueryGuardGateDecision decision) {
        return service(executed, decision, new ArrayList<>());
    }

    @SuppressWarnings("unchecked")
    private static DbBrowseService service(AtomicReference<String> executed, QueryGuardGateDecision decision,
                                           List<String> judged) {
        DbSourceService connections = mock(DbSourceService.class);
        when(connections.dbSourceForTurn(anyString(), any())).thenReturn(Optional.of(CONNECTION));

        SemanticSqlGateway semantic = mock(SemanticSqlGateway.class);
        when(semantic.rewrite(any())).thenReturn(new SemanticSqlGateway.Rewritten(SQL, null, List.of(),
                List.of(), Map.of(), Map.of(), Set.of(), null, null, null));
        when(semantic.toExecutable(any(), any())).thenReturn(new SemanticSqlGateway.Executable(
                ExecutableSqlFixtures.of(SQL), null, false, null, List.of(), false, false, List.of(), List.of(),
                List.of(), Set.of(), SQL, List.of()));

        SqlExecutor executor = mock(SqlExecutor.class);
        when(executor.streamBounded(any(), any(), any(), anyString(), anyString(), any(), any())).thenAnswer(inv -> {
            executed.set(inv.getArgument(0).toString());
            return false;
        });

        QueryGuardGateService gate = mock(QueryGuardGateService.class);
        when(gate.evaluate(anyString(), eq(CONNECTION), eq("user"), any())).thenAnswer(inv -> {
            judged.add(inv.getArgument(0));
            return decision;
        });
        ObjectProvider<QueryGuardGateService> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(gate);

        return new DbBrowseService(connections, mock(UniverseSourceViewService.class),
                mock(SettingService.class), mock(InformationSchemaService.class), executor, semantic,
                mock(PhysicalSqlGateway.class), mock(TableRemarkService.class), mock(AccessShapingService.class),
                mock(ReverseCodeMappingApplier.class), provider);
    }
}
