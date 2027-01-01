package com.daquv.quvi.service.eval;

import com.daquv.quvi.dto.eval.EvalComparisonOptions;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.MaskFormat;
import com.daquv.quvi.fixture.BeanProviders;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.eval.spill.GradingSpill;
import com.daquv.quvi.service.federation.FederationQueryExecutor;
import com.daquv.quvi.service.federation.FederationSliceSink;
import com.daquv.quvi.service.federation.FederationSubstrate;
import com.daquv.quvi.service.federation.LoadLineageRegistry;
import com.daquv.quvi.service.federation.federationsql.FederationSqlRunner;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.SqlSourceRouter;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier;
import com.daquv.quvi.service.sql.ExecutableSql;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.GoldSqlTemplateResolver;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlRequest;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.SqlServiceFactory;
import com.daquv.quvi.service.sql.StatementTargetResolver;
import com.daquv.quvi.service.sql.access.AccessShaper;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.service.sql.mask.SensitiveMasker;
import com.daquv.quvi.service.universe.UniverseService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 두 DB Source 로 나뉘어 도는 Gold SQL 이 Hide from everyone 컬럼을 {@code SELECT *} 로만 읽어 어느 문장에도
 * 그 이름이 없어도, 결과 머리에 그 컬럼이 있으면 닿은 것이다: Eval 결과는 암호화되고 채점 화면은 그 값을 가린다. 그런 컬럼이
 * 없는 결과는 닿지 않은 것으로 남는다. 채점 범위를 디스크로 내리든 힙에 모으든 같다. 분할·적재·조합은 실물이다.
 *
 * Rule: DM-C1, DM-C2
 */
class SplitGoldTouchesStarColumnTest {

    private static final Long VERSION = 7L;
    private static final SensitiveMasker.Catalog SSN_HIDDEN =
            new SensitiveMasker.Catalog(Map.of("ssn", MaskFormat.FULL), Set.of("id", "ssn", "cust_id", "amt"));

    @TempDir
    Path spillDir;

    private final DbSource customersDb = ConnectionFixtures.createPostgresConnection();
    private final DbSource ordersDb = ConnectionFixtures.createOracleConnection();
    private final FederationSubstrate substrate = new FederationSubstrate(new LoadLineageRegistry(),
            FederationSubstrate.Settings.builder().sliceMaxRows(1_000).build());
    private final SqlExecutor sqlExecutor = mock(SqlExecutor.class);
    private final SemanticSqlGateway gateway = mock(SemanticSqlGateway.class);
    private final UniverseService universeService = mock(UniverseService.class);
    private final ReverseCodeMappingApplier noCodeMappings = mock(ReverseCodeMappingApplier.class);
    private FederationSqlRunner runner;

    @BeforeEach
    void setUp() {
        SqlSourceRouter router = mock(SqlSourceRouter.class);
        when(router.reservedNames(VERSION)).thenReturn(Set.of("customers", "orders"));
        when(router.route(any(), any())).thenAnswer(inv -> routeOf(inv.<Set<String>>getArgument(1).toString()));
        when(universeService.defaultDbConnectionForUniverse(any())).thenReturn(Optional.of(customersDb));
        when(universeService.dbConnectionForBinding(1L)).thenReturn(Optional.of(customersDb));
        when(universeService.dbConnectionForBinding(2L)).thenReturn(Optional.of(ordersDb));
        AccessShaper shaper = mock(AccessShaper.class);
        when(shaper.sensitiveCatalog()).thenReturn(SSN_HIDDEN);
        when(shaper.operatorCatalog()).thenReturn(SSN_HIDDEN);
        when(shaper.userCatalog()).thenReturn(SSN_HIDDEN);
        when(gateway.rewrite(any())).thenAnswer(inv -> {
            SemanticSqlRequest request = inv.getArgument(0);
            return new SemanticSqlGateway.Rewritten(request.sql(), null, List.of(), List.of(), Map.of(), Map.of(),
                    Set.of(), null, routeOf(request.sql()),
                    new StatementTargetResolver.Target(request.connection(), shaper, null, null));
        });
        when(gateway.toExecutable(any(), any())).thenAnswer(inv ->
                ExecutableSqlFixtures.executable(((SemanticSqlGateway.Rewritten) inv.getArgument(0)).sql()));
        when(sqlExecutor.executeForFederationStreaming(any(ExecutableSql.class), any(DbSource.class),
                anyString(), anyString(), anyInt(), any(), any())).thenAnswer(inv -> {
            SqlResult rows = inv.getArgument(1) == customersDb ? customers() : orders();
            FederationSliceSink sink = inv.getArgument(5);
            sink.open(rows.columns());
            sink.accept(rows.rows());
            return (long) rows.rows().size();
        });
        SqlServiceFactory analyzers = mock(SqlServiceFactory.class);
        when(analyzers.createSqlAnalysis(any(), anyString(), eq("duckdb"), any()))
                .thenReturn(new SqlAnalysisService(null, "duckdb"));
        when(noCodeMappings.apply(any(), any(), any(), any())).thenReturn(Set.of());
        FederationQueryExecutor federation = new FederationQueryExecutor(sqlExecutor, substrate, analyzers, null,
                gateway, null, substrate.lineage(), BeanProviders.absent(), BeanProviders.absent());
        runner = new FederationSqlRunner(federation, substrate, router, universeService, noCodeMappings, gateway);
    }

    @AfterEach
    void tearDown() {
        substrate.shutdown();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aHiddenColumnThatOnlyTheResultHeaderNamesIsTouchedAndMasked(boolean spills) {
        try (EvalComparisonJudge.GoldRun gold = openGold("SELECT * FROM c JOIN o ON c.id = o.cust_id", spills)) {
            assertThat(gold.assembled()).isTrue();
            assertThat(gold.touchedSensitive()).isTrue();
            int ssn = gold.result().columns().stream().map(ColumnHeader::name).toList().indexOf("ssn");
            assertThat(ssn).isNotNegative();
            assertThat(gold.operatorPlan()).containsKey(ssn);
            assertThat(gold.userPlan()).containsKey(ssn);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aResultWithoutTheHiddenColumnStaysUntouched(boolean spills) {
        try (EvalComparisonJudge.GoldRun gold = openGold("SELECT c.id, o.amt FROM c JOIN o ON c.id = o.cust_id",
                spills)) {
            assertThat(gold.touchedSensitive()).isFalse();
            assertThat(gold.operatorPlan()).isEmpty();
            assertThat(gold.userPlan()).isEmpty();
        }
    }

    private EvalComparisonJudge.GoldRun openGold(String assembly, boolean spills) {
        EvalComparisonJudge judge = EvalComparisonServiceFixtures.over(sqlExecutor, mock(TextStoreService.class),
                        noCodeMappings, gateway, mock(SlVersionService.class), universeService)
                .goldFederation(runner)
                .gradingSpill(new GradingSpill(spills ? spillDir.toString() : null, 0, null))
                .buildJudge();
        String sql = "WITH c AS (SELECT * FROM customers), o AS (SELECT * FROM orders) " + assembly;
        return judge.openGold(EvalCase.builder().build(), new GoldSqlTemplateResolver.Resolved(sql, List.of()), null,
                EvalComparisonOptions.builder().versionId(VERSION).build(), "u-1", "wf-gold");
    }

    private static SqlSourceRouter.Route routeOf(String text) {
        boolean customers = text.contains("customers");
        return new SqlSourceRouter.Route(customers ? 1L : 2L, List.of(customers ? "customers" : "orders"), null);
    }

    private static SqlResult customers() {
        return new SqlResult(
                List.of(new ColumnHeader("id", ColumnType.BIGINT), new ColumnHeader("ssn", ColumnType.VARCHAR)),
                List.<Object[]>of(new Object[]{1L, "900101-1234567"}));
    }

    private static SqlResult orders() {
        return new SqlResult(
                List.of(new ColumnHeader("cust_id", ColumnType.BIGINT), new ColumnHeader("amt", ColumnType.BIGINT)),
                List.<Object[]>of(new Object[]{1L, 100L}));
    }
}
