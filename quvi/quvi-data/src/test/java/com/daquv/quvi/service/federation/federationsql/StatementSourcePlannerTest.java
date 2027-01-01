package com.daquv.quvi.service.federation.federationsql;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.SqlSourceRouter;
import com.daquv.quvi.service.sl.EvalCaseSqlAnalyzer;
import com.daquv.quvi.service.sql.analyze.AnalysisFixtures;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 문장이 어디서 돌지는 읽는 테이블로 유도하고, 한 source 면 거기서·서브쿼리 단위로 갈리면 분할
 * 실행으로 간다. Gold 만이 아니라 사람이 쓴 어떤 문장(수집 쿼리 등)도 같은 판정을 지난다. model 을 하나도 안 짚은 문장은
 * Universe 의 DB 소스가 하나일 때만 그 소스로 가고, 여럿이면 기본 소스를 고르지 않고 거부한다.
 *
 * Rule: SX-I11, SX-A6, TI-I87
 */
class StatementSourcePlannerTest {

    private static final String USER = "curator";
    private static final long UNIVERSE = 10L;
    private static final long VERSION = 100L;
    private static final String SQL = "SELECT name, code_value FROM tb_code";

    private final FederationSqlRunner federationSqlRunner = mock(FederationSqlRunner.class);
    private final SqlSourceRouter router = mock(SqlSourceRouter.class);
    private final SqlAnalysisService analysis = mock(SqlAnalysisService.class);
    private final UniverseService universeService = mock(UniverseService.class);
    private final DbSourceService dbConnectionService = mock(DbSourceService.class);
    private final DbSource raDb = mock(DbSource.class);
    private StatementSourcePlanner planner;

    @BeforeEach
    void setUp() {
        LayerVersion main = mock(LayerVersion.class);
        when(main.getVersionId()).thenReturn(VERSION);
        SlVersionService slVersionService = mock(SlVersionService.class);
        when(slVersionService.findMainVersionForUniverse(UNIVERSE)).thenReturn(Optional.of(main));
        EvalCaseSqlAnalyzer analyzer = mock(EvalCaseSqlAnalyzer.class);
        when(analyzer.createShared(eq(VERSION), eq(null), eq(USER))).thenReturn(analysis);
        when(analysis.analyze(SQL, false)).thenReturn(AnalysisFixtures.analyzed().tables("tb_code").build());
        when(universeService.dbSourceIdsOf(UNIVERSE)).thenReturn(List.of());
        planner = new StatementSourcePlanner(federationSqlRunner, router, analyzer, slVersionService, universeService,
                dbConnectionService);
    }

    @Test
    @DisplayName("읽는 테이블이 한 source 에 있으면 그 source 의 연결에서 돈다")
    void tablesOfOneSource_runThere() {
        when(federationSqlRunner.prepare(SQL, VERSION)).thenReturn(Optional.empty());
        when(router.route(VERSION, Set.of("tb_code"))).thenReturn(new SqlSourceRouter.Route(2L, List.of("code"), null));
        when(universeService.dbConnectionForBinding(2L)).thenReturn(Optional.of(raDb));

        assertThat(planner.plan(SQL, USER, UNIVERSE, null)).isEqualTo(new StatementSourcePlanner.Single(raDb));
    }

    @Test
    @DisplayName("서브쿼리 단위로 source 가 갈리면 소스를 하나로 못 박지 않고 분할 실행으로 간다")
    void subqueriesSpanningSources_goToSplitExecution() {
        FederationSqlRunner.Prepared prepared = new FederationSqlRunner.Prepared(
                new StatementSplitter.Plan(List.of(), "SELECT 1"), java.util.Map.of());
        when(federationSqlRunner.prepare(SQL, VERSION)).thenReturn(Optional.of(prepared));

        assertThat(planner.plan(SQL, USER, UNIVERSE, null)).isEqualTo(new StatementSourcePlanner.FederationSql(prepared));
        verify(router, never()).route(any(), any());
    }

    @Test
    @DisplayName("나눌 수 없이 source 가 갈린 문장은 거부하고, 나눌 수 없는 까닭을 함께 알린다")
    void unsplittableFederationSql_isRefusedWithTheSplitProblem() {
        when(federationSqlRunner.prepare(SQL, VERSION)).thenThrow(new IllegalArgumentException("조합 문장이 table 을 직접 읽습니다."));
        when(router.route(VERSION, Set.of("tb_code")))
                .thenReturn(new SqlSourceRouter.Route(null, List.of("a", "b"), "함께 읽을 수 없는 테이블이 섞였습니다."));

        assertThatThrownBy(() -> planner.plan(SQL, USER, UNIVERSE, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("함께 읽을 수 없는 테이블")
                .hasMessageContaining("조합 문장이 table 을 직접 읽습니다.");
    }

    @Test
    @DisplayName("model 을 안 짚은 문장은 DB 소스가 하나뿐인 Universe 에서만 그 소스로 간다")
    void statementWithoutTables_goesToTheOnlySource() {
        when(federationSqlRunner.prepare(SQL, VERSION)).thenReturn(Optional.empty());
        when(router.route(VERSION, Set.of("tb_code"))).thenReturn(new SqlSourceRouter.Route(null, List.of(), null));
        when(universeService.findSoleDbConnectionForUniverse(UNIVERSE)).thenReturn(Optional.of(raDb));

        assertThat(planner.plan(SQL, USER, UNIVERSE, null)).isEqualTo(new StatementSourcePlanner.Single(raDb));
    }

    @Test
    @DisplayName("DB 소스가 여럿인데 model 을 안 짚은 문장은 기본 소스를 고르지 않고 거부한다")
    void statementWithoutTables_inAMultiSourceUniverse_isRefused() {
        when(federationSqlRunner.prepare(SQL, VERSION)).thenReturn(Optional.empty());
        when(router.route(VERSION, Set.of("tb_code"))).thenReturn(new SqlSourceRouter.Route(null, List.of(), null));
        when(universeService.findSoleDbConnectionForUniverse(UNIVERSE)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> planner.plan(SQL, USER, UNIVERSE, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Semantic Layer 에 하나도 없어");
    }
}
