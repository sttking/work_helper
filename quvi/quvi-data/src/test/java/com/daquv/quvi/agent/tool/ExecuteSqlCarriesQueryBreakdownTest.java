package com.daquv.quvi.agent.tool;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.service.workspace.TokenEstimator;
import com.daquv.quvi.service.dbbrowse.AgentSqlServiceFixtures;
import com.daquv.quvi.service.dbbrowse.DbBrowseService;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.dbbrowse.TableRemarkService;
import com.daquv.quvi.service.workspace.ReadBudget;
import com.daquv.quvi.service.sl.SqlSourceRouter;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier;
import com.daquv.quvi.service.sl.manifest.SemanticLayerLoader;
import com.daquv.quvi.service.sl.manifest.SemanticNames;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.FirstPassNames;
import com.daquv.quvi.service.sql.PresentationConfig;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.StatementTargetResolver;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.sql.analyze.SelectAliasTrace;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.service.sql.analyze.SqlReferences;
import com.daquv.quvi.service.universe.UniverseSourceViewService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — the data surface's direct ExecuteSql hands back the breakdown of the SQL it ran with that
 * result, in the agent's vocabulary (a physical name the agent wrote reads as its semantic name) and without the
 * machine-only {@code deep} key. A continuation read returns rows of a result already returned and does not repeat it.
 *
 * Rule: QB-I9
 */
class ExecuteSqlCarriesQueryBreakdownTest {

    private static final Map<String, Object> MANIFEST = Map.of(
            "semantic_tables", List.of(
                    Map.of("name", "orders", "universe_source_id", 1,
                            "node_relation", Map.of("alias", "t_ord", "schema_name", "sales"),
                            "columns", List.of(
                                    Map.of("name", "amount", "column", "ord_amt"),
                                    Map.of("name", "ordered_at", "column", "ord_dt")))),
            "expressions", List.of());
    private static final String SQL = "SELECT SUM(ord_amt) AS total FROM sales.t_ord WHERE ord_dt >= '2026-01-01'";
    private static final DbSource CONNECTION = DbSource.builder()
            .id(7L).dbType(DbType.POSTGRESQL).databaseName("db").build();

    private final ExecuteSqlHandler handler = new ExecuteSqlHandler(AgentSqlServiceFixtures.over(service()),
            userId -> CONNECTION, new ReadBudget(64, TokenEstimator.fixed(1)), null,
            PresentationConfig.PRODUCTION.toBuilder().fullViewMaxChars(64).build());

    @Test
    void aFirstRunCarriesTheBreakdownInSemanticNamesWithoutTheDeepKey() throws Exception {
        JsonNode data = call(state(), Map.of("sql", SQL)).path("data");

        JsonNode breakdown = data.path("queryBreakdown");
        JsonNode filter = breakdown.path("filters").get(0);
        assertThat(filter.path("source_table").asText()).isEqualTo("orders");
        assertThat(filter.path("column").asText()).isEqualTo("ordered_at");
        assertThat(breakdown.path("metrics")).hasSize(1);
        assertThat(breakdown.has("deep")).isFalse();
    }

    @Test
    void aContinuationReadDoesNotRepeatIt() throws Exception {
        AgentState state = state();
        JsonNode first = call(state, Map.of("sql", SQL)).path("data");
        assertThat(first.has("nextOffset")).isTrue();

        JsonNode next = call(state, Map.of("resultIndex", first.path("resultIndex").asInt(),
                "offset", first.path("nextOffset").asInt())).path("data");

        assertThat(next.path("rows")).isNotEmpty();
        assertThat(next.has("queryBreakdown")).isFalse();
    }

    private JsonNode call(AgentState state, Map<String, Object> args) throws Exception {
        return JsonMappers.DEFAULT.readTree(whenSuccess("ExecuteSql", handler.execute(state, "ExecuteSql", args)));
    }

    private static AgentState state() {
        AgentState state = new AgentState();
        state.setUserId("op");
        state.setVersionId(42L);
        return state;
    }

    private static DbBrowseService service() {
        SqlAnalysisService analysis = new SqlAnalysisService(new SemanticLayerLoader("op", null) {
            @Override
            public Map<String, Object> loadSemanticLayer() {
                return MANIFEST;
            }
        }, "postgres");
        SemanticSqlGateway semantic = mock(SemanticSqlGateway.class);
        when(semantic.rewrite(any())).thenAnswer(inv -> new SemanticSqlGateway.Rewritten(SQL, null, List.of(),
                List.of(), Map.of(), Map.of(), Map.of(), Set.of("t_ord"), namedFirstPass(analysis),
                new SqlSourceRouter.Route(1L, List.of("orders"), null),
                new StatementTargetResolver.Target(CONNECTION, null, "postgres", analysis),
                SelectAliasTrace.Concatenations.NONE));
        when(semantic.toExecutable(any(), any())).thenReturn(ExecutableSqlFixtures.executable(SQL));
        when(semantic.resolveVersionId(any())).thenReturn(42L);

        // 글자 예산보다 많은 행 — 첫 page 뒤에 이어 읽을 자리가 선다.
        SqlExecutor executor = mock(SqlExecutor.class);
        when(executor.streamBounded(any(), any(), any(), anyString(), anyString(), any(), any())).thenAnswer(inv -> {
            SqlExecutor.RowBatchHandler sink = inv.getArgument(5);
            sink.onHeader(List.of(new ColumnHeader("total", ColumnType.INTEGER)));
            List<Object[]> rows = new ArrayList<>();
            for (int i = 0; i < 100; i++) {
                rows.add(new Object[] {i});
            }
            sink.onBatch(rows);
            return false;
        });

        AccessShapingService shaping = mock(AccessShapingService.class);
        when(shaping.shaperForConnection(any(), anyString())).thenReturn(Optional.empty());

        return new DbBrowseService(mock(DbSourceService.class), mock(UniverseSourceViewService.class),
                mock(SettingService.class), mock(InformationSchemaService.class), executor,
                semantic, mock(PhysicalSqlGateway.class), mock(TableRemarkService.class), shaping,
                mock(ReverseCodeMappingApplier.class));
    }

    // 관문이 내는 1차 분석처럼 semantic 이름으로 접어 둔다 — 접는 것은 관문의 일이다.
    private static SqlAnalysisService.AnalyzeSqlResult namedFirstPass(SqlAnalysisService analysis) {
        SqlAnalysisService.AnalyzeSqlResult raw = analysis.analyze(SQL, false);
        SemanticNames names = SemanticNames.of(MANIFEST);
        SqlReferences.References references = FirstPassNames.references(raw.getReferences(), names, 1L);
        return raw.withNames(references,
                FirstPassNames.breakdown(raw.getClauseBreakdown(), names, 1L, references.tables()));
    }
}
