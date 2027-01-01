package com.daquv.quvi.service.federation.federationsql;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.ExecutionRewrite;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.MaskFormat;
import com.daquv.quvi.exception.AccessRefusalException;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.StatementRefusedException;
import com.daquv.quvi.fixture.BeanProviders;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.federation.FederationQueryExecutor;
import com.daquv.quvi.service.federation.FederationSliceSink;
import com.daquv.quvi.service.federation.FederationSubstrate;
import com.daquv.quvi.service.federation.LoadLineageRegistry;
import com.daquv.quvi.service.federation.FederationSqlPath;
import com.daquv.quvi.service.sl.SlVersionQueryService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.SqlSourceRouter;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier;
import com.daquv.quvi.service.sql.access.AccessShaper;
import com.daquv.quvi.service.sql.ExecutableSql;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.ExecutionUniverseResolver;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlRequest;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.StatementTargetResolver;
import com.daquv.quvi.service.sql.SqlServiceFactory;
import com.daquv.quvi.service.sql.analyze.SelectAliasTrace;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.service.sql.analyze.SqlAnalyzer;
import com.daquv.quvi.service.sql.mask.SensitiveMasker;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 보고서 데이터셋·Data Endpoint 가 든 문장이 DB Source 를 걸치면, 그 둘이 함께 쓰는 실행 코어가 문장을
 * 조각으로 나눠 조각마다 자기 소스에서 돌리고 DuckDB 에서 합친다. 조각 하나하나는 단일 소스 문장과 같은 관문을 지나므로
 * 조각에 걸린 Access Rule 이 결과의 사실로 남고, 조각이 읽은 민감 컬럼은 합친 결과에서도 가려진다 — 조각의 Masking 판정으로
 * 되짚으므로 함수를 거친 조각 컬럼은 첫 인자가 평문이어도 통째로 가려지고, Masking 판정이 없는 조각의 컬럼은 되짚지 못한 것으로
 * 남는다. 적재는 호출마다 새 범위에
 * 놓여, 호출한 workflow 가 이미 들고 있던 적재를 건드리지 않는다. 조각에 걸린 table 거부는 조각 거부로 접히지 않고 단일 소스
 * 문장과 같은 등급으로, 조각이 읽는 table 이름 없이 나간다. 나눌지와 조각의 소스는 실행하는 사람이 지금 고른 Universe 가 아니라
 * 단일 소스 문장과 같은 해소(저장된 문장의 DB Source)로 정한 version 으로 판정하고, 그 해소가 거절되면 다른 Universe 로 내려가지
 * 않고 실행하지 않는다. 조각이 가린 컬럼을 읽었으면
 * 조각과 조합의 형변환 오류는 원본 값을 품은 원문 없이 나간다. 행을 거르는 Access Rule 이 걸린 조각의 형변환 오류도 권한 밖
 * 행의 값을 품은 원문 없이 나간다. 조각의 DB 나 조합이 열 규칙이 가린 컬럼을 없다고 하면 단일 소스 문장과 같은 열 권한 등급으로
 * 나가고, 그 조각이 가리지 않은 이름이면 DB 의 실패 그대로다. 소스 실행과 관문만 대체했고 적재·조합·문장 분석은 실물이다.
 *
 * Rule: AS-I5, AS-I14, AS-I16, FED-I13.1, DM-I5, DM-O1, UNI-C15
 */
class FederationSqlReportStatementTest {

    private static final String USER = "u-1";
    private static final String WF = "wf-report";
    private static final Long UNIVERSE = 3L;
    private static final Long VERSION = 7L;
    /** 실행하는 사람이 나중에 옮겨 간 Universe — 같은 이름의 semantic table 을 다른 DB Source 에 둔다. */
    private static final Long OTHER_UNIVERSE = 4L;
    private static final Long OTHER_VERSION = 13L;
    private static final Set<String> MODELS = Set.of("orders", "customers");
    private static final String CLOSED = "이 요청자에게 닫힌 데이터를 참조해 쿼리를 실행하지 않았습니다.";

    private static final String FEDERATION_SQL = """
            WITH o AS (SELECT cust_id, amt FROM orders),
                 c AS (SELECT cust_id, grade FROM customers)
            SELECT c.grade, SUM(o.amt)::BIGINT AS total
            FROM o JOIN c ON o.cust_id = c.cust_id::BIGINT GROUP BY ALL ORDER BY c.grade
            """;

    private final DbSource pg = ConnectionFixtures.createPostgresConnection();
    private final DbSource oracle = ConnectionFixtures.createOracleConnection();
    private final DbSource otherPg = ConnectionFixtures.createConnection(30L, DbType.POSTGRESQL);
    private final DbSource otherOracle = ConnectionFixtures.createConnection(40L, DbType.ORACLE);

    private final FederationSubstrate substrate = new FederationSubstrate(new LoadLineageRegistry(),
            FederationSubstrate.Settings.builder().sliceMaxRows(100_000).build());
    private final SqlExecutor sqlExecutor = mock(SqlExecutor.class);
    private final SqlSourceRouter sourceRouter = mock(SqlSourceRouter.class);
    private final SemanticSqlGateway gateway = mock(SemanticSqlGateway.class);
    private final UniverseService universeService = mock(UniverseService.class);
    private final SettingService settings = mock(SettingService.class);
    private final SlVersionService versions = mock(SlVersionService.class);
    private final AccessShaper shaper = mock(AccessShaper.class);

    /** 관문을 지난 문장 — 조각마다 하나씩 남는다. */
    private final List<String> gated = new ArrayList<>();
    /** Access Rule 이 걸리는 model. */
    private final Set<String> ruled = ConcurrentHashMap.newKeySet();
    /** table 거부({@code deny})가 막는 model. */
    private final Set<String> denied = ConcurrentHashMap.newKeySet();
    /** model → 열 규칙이 가린 컬럼. */
    private final Map<String, String> hidden = new ConcurrentHashMap<>();

    private FederationQueryExecutor core;
    private FederationSqlRunner runner;

    @BeforeEach
    void setUp() {
        FederationSqlPath[] path = new FederationSqlPath[1];
        SqlServiceFactory analyzers = mock(SqlServiceFactory.class);
        lenient().when(analyzers.createSqlAnalysis(any(), anyString(), eq("duckdb"), any()))
                .thenReturn(new SqlAnalysisService(null, "duckdb"));
        core = new FederationQueryExecutor(sqlExecutor, substrate, analyzers, null, gateway, null,
                substrate.lineage(), BeanProviders.absent(),
                BeanProviders.of((sql, versionId, workflowId, userId, sink) ->
                        path[0].stream(sql, versionId, workflowId, userId, sink)));
        runner = new FederationSqlRunner(core, substrate, sourceRouter, universeService,
                mock(ReverseCodeMappingApplier.class), gateway);
        path[0] = new FederationSqlStreams(runner, core);

        LayerVersion main = mock(LayerVersion.class);
        lenient().when(main.getVersionId()).thenReturn(VERSION);
        lenient().when(settings.universeIdOf(USER)).thenReturn(UNIVERSE);
        lenient().when(versions.findMainVersionForUniverse(UNIVERSE)).thenReturn(Optional.of(main));
        LayerVersion otherMain = mock(LayerVersion.class);
        lenient().when(otherMain.getVersionId()).thenReturn(OTHER_VERSION);
        lenient().when(versions.findMainVersionForUniverse(OTHER_UNIVERSE)).thenReturn(Optional.of(otherMain));
        // 저장된 문장의 DB Source 로 version 을 푸는 자리는 실물 해소(Universe 를 정하는 한 자리)에 잇는다 — 실행하는 사람의
        // Universe 는 그 DB Source 를 묶을 때만 이긴다.
        ExecutionUniverseResolver universes = new ExecutionUniverseResolver(settings, universeService,
                mock(SlVersionQueryService.class));
        lenient().when(gateway.resolveVersionId(any())).thenAnswer(inv -> {
            SemanticSqlRequest request = inv.getArgument(0);
            if (request.versionId() != null) {
                return request.versionId();
            }
            Long universeId = universes.resolve(request.connection().getId(), request.userId());
            return versions.findMainVersionForUniverse(universeId).map(LayerVersion::getVersionId).orElseThrow();
        });
        lenient().when(universeService.universeIdForDbConnection(pg.getId())).thenReturn(UNIVERSE);
        lenient().when(universeService.universeIdForDbConnection(oracle.getId())).thenReturn(UNIVERSE);
        lenient().when(universeService.universeIdForDbConnection(otherPg.getId())).thenReturn(OTHER_UNIVERSE);
        lenient().when(universeService.universeIdForDbConnection(otherOracle.getId())).thenReturn(OTHER_UNIVERSE);
        // 묶지 않은 DB Source 는 binding 이 없다 — mock 기본값 0 은 "묶었다" 로 읽힌다.
        lenient().when(universeService.universeSourceIdFor(any(), any())).thenReturn(null);
        lenient().when(universeService.universeSourceIdFor(UNIVERSE, pg.getId())).thenReturn(1L);
        lenient().when(universeService.universeSourceIdFor(UNIVERSE, oracle.getId())).thenReturn(2L);
        lenient().when(universeService.universeSourceIdFor(OTHER_UNIVERSE, otherPg.getId())).thenReturn(3L);
        lenient().when(universeService.universeSourceIdFor(OTHER_UNIVERSE, otherOracle.getId())).thenReturn(4L);
        lenient().when(sourceRouter.reservedNames(VERSION)).thenReturn(MODELS);
        lenient().when(sourceRouter.reservedNames(OTHER_VERSION)).thenReturn(MODELS);
        lenient().when(sourceRouter.route(any(), any()))
                .thenAnswer(inv -> routeOf(inv.getArgument(0), inv.getArgument(1)));
        lenient().when(universeService.dbConnectionForBinding(1L)).thenReturn(Optional.of(pg));
        lenient().when(universeService.dbConnectionForBinding(2L)).thenReturn(Optional.of(oracle));
        lenient().when(universeService.dbConnectionForBinding(3L)).thenReturn(Optional.of(otherPg));
        lenient().when(universeService.dbConnectionForBinding(4L)).thenReturn(Optional.of(otherOracle));
        lenient().when(shaper.userCatalog()).thenReturn(null);
        lenient().when(shaper.operatorCatalog()).thenReturn(null);
        lenient().when(gateway.rewrite(any())).thenAnswer(inv -> {
            SemanticSqlRequest request = inv.getArgument(0);
            String sql = request.sql();
            SqlSourceRouter.Route route = routeOf(tablesIn(sql));
            // 되짚기는 실제 분석기로 읽는다 — 손으로 넣으면 역매핑 계보와 Masking 되짚기가 함수를 달리 읽는 차이가 잠기지 않는다.
            SqlAnalyzer.Analysis a = route.rejectReason() == null
                    ? SqlAnalyzer.analyze(sql, "postgres", null, false) : null;
            return new SemanticSqlGateway.Rewritten(sql, route.rejectReason(), List.of(), List.of(),
                    a == null ? Map.of() : a.selectAliasTrace(), a == null ? Map.of() : a.maskingAliasTrace(),
                    a == null ? Map.of() : a.selectSourceTables(), Set.of(), null, route,
                    new StatementTargetResolver.Target(request.connection(), shaper, null, null),
                    SelectAliasTrace.Concatenations.NONE, Map.of(), a == null ? Map.of() : a.lineageAliasTrace());
        });
        lenient().when(gateway.toExecutable(any(), any())).thenAnswer(inv -> {
            String sql = ((SemanticSqlGateway.Rewritten) inv.getArgument(0)).sql();
            gated.add(sql);
            if (tablesIn(sql).stream().anyMatch(denied::contains)) {
                return new SemanticSqlGateway.Executable(null, null, true, CLOSED, List.of(), true, false, List.of(),
                        List.of(), List.of(), Set.of(), sql, List.of());
            }
            Optional<String> hiding = tablesIn(sql).stream().filter(hidden::containsKey).findFirst();
            if (hiding.isPresent()) {
                String column = hidden.get(hiding.get());
                AccessShaper.AppliedRule rule = new AccessShaper.AppliedRule(hiding.get(), "column", "cust_id",
                        hiding.get(), null);
                return ExecutableSqlFixtures.executable(sql, true, List.of(rule),
                        List.of(new AccessShaper.KnownColumnList(rule, Map.of(column, column))));
            }
            List<AccessShaper.AppliedRule> rules = tablesIn(sql).stream().filter(ruled::contains)
                    .map(m -> new AccessShaper.AppliedRule(m, "WHERE", m + "_id > 0", m, null)).toList();
            return ExecutableSqlFixtures.executable(sql, !rules.isEmpty(), rules);
        });
        lenient().when(sqlExecutor.executeForFederationStreaming(any(ExecutableSql.class), any(DbSource.class),
                anyString(), anyString(), anyInt(), any(), any())).thenAnswer(inv -> {
            DbSource to = inv.getArgument(1);
            String piece = inv.getArgument(0, ExecutableSql.class).sql();
            SqlResult produced = to == pg || to == otherPg ? ordersRows() : to == otherOracle ? otherCustomersRows()
                    : piece.contains("jumin_no")
                    ? whoRows(piece.contains("AS nick_name") ? "nick_name" : "who") : customersRows();
            FederationSliceSink sink = inv.getArgument(5);
            sink.open(produced.columns());
            sink.accept(produced.rows());
            return (long) produced.rows().size();
        });
    }

    @AfterEach
    void tearDown() {
        substrate.shutdown();
    }

    private static SqlResult ordersRows() {
        return new SqlResult(
                List.of(new ColumnHeader("cust_id", ColumnType.BIGINT), new ColumnHeader("amt", ColumnType.BIGINT)),
                List.<Object[]>of(new Object[]{1L, 100L}, new Object[]{1L, 50L}, new Object[]{2L, 70L}));
    }

    private static SqlResult customersRows() {
        return new SqlResult(
                List.of(new ColumnHeader("cust_id", ColumnType.VARCHAR), new ColumnHeader("grade", ColumnType.VARCHAR)),
                List.<Object[]>of(new Object[]{"1", "gold"}, new Object[]{"2", "silver"}));
    }

    private static SqlResult otherCustomersRows() {
        return new SqlResult(
                List.of(new ColumnHeader("cust_id", ColumnType.VARCHAR), new ColumnHeader("grade", ColumnType.VARCHAR)),
                List.<Object[]>of(new Object[]{"1", "bronze"}, new Object[]{"2", "bronze"}));
    }

    private static SqlResult whoRows(String alias) {
        return new SqlResult(
                List.of(new ColumnHeader("cust_id", ColumnType.VARCHAR), new ColumnHeader(alias, ColumnType.VARCHAR)),
                List.<Object[]>of(new Object[]{"1", "kim"}, new Object[]{"2", "900101-1234567"}));
    }

    private static Set<String> tablesIn(String sql) {
        Set<String> out = new LinkedHashSet<>();
        for (String m : MODELS) {
            if (sql.toLowerCase(Locale.ROOT).contains(m)) {
                out.add(m);
            }
        }
        return out;
    }

    private static SqlSourceRouter.Route routeOf(Set<String> models) {
        return routeOf(VERSION, models);
    }

    /** 다른 Universe 의 version 에서는 같은 이름의 semantic table 이 그 Universe 의 DB Source(binding 3·4)에 있다. */
    private static SqlSourceRouter.Route routeOf(Long versionId, Set<String> models) {
        long offset = OTHER_VERSION.equals(versionId) ? 2L : 0L;
        Set<Long> sources = new LinkedHashSet<>();
        for (String m : models) {
            sources.add((m.equalsIgnoreCase("orders") ? 1L : 2L) + offset);
        }
        if (sources.isEmpty()) {
            return new SqlSourceRouter.Route(null, List.of(), null);
        }
        if (sources.size() > 1) {
            return new SqlSourceRouter.Route(null, List.copyOf(models), "소스가 갈렸습니다.");
        }
        return new SqlSourceRouter.Route(sources.iterator().next(), List.copyOf(models), null);
    }

    /** 실행 코어의 결과와 흘러온 행. */
    private record Ran(FederationQueryExecutor.ShapedStream stream, List<List<Object>> rows) {
    }

    private Ran run(String sql) {
        List<List<Object>> rows = new ArrayList<>();
        FederationQueryExecutor.ShapedStream stream = core.executeShapedStreaming(sql, pg, WF, USER,
                FederationQueryExecutor.REPORT_STREAM_BATCH, new SqlExecutor.RowBatchHandler() {
                    @Override
                    public void onHeader(List<ColumnHeader> columns) {
                    }

                    @Override
                    public void onBatch(List<Object[]> batch) {
                        for (Object[] row : batch) {
                            rows.add(new ArrayList<>(Arrays.asList(row)));
                        }
                    }
                });
        return new Ran(stream, rows);
    }

    @Test
    @DisplayName("두 DB Source 를 CTE 로 나눠 읽는 문장 — 조각마다 관문을 지나 자기 소스에서 돌고 DuckDB 에서 합쳐진다")
    void federationSqlRunsThroughTheSharedCore() {
        Ran ran = run(FEDERATION_SQL);

        assertThat(ran.rows()).containsExactly(List.of("gold", 150L), List.of("silver", 70L));
        assertThat(gated).containsExactlyInAnyOrder("SELECT cust_id, amt FROM orders",
                "SELECT cust_id, grade FROM customers");
    }

    @Test
    @DisplayName("저장된 문장은 실행하는 사람이 다른 Universe 로 옮겨 가도 그 문장의 DB Source 가 정한 Universe 의 소스에서 나눠 돈다")
    void federationSqlRunsInTheUniverseItsDbSourceResolvesTo() {
        when(settings.universeIdOf(USER)).thenReturn(OTHER_UNIVERSE);

        Ran ran = run(FEDERATION_SQL);

        assertThat(ran.rows()).containsExactly(List.of("gold", 150L), List.of("silver", 70L));
    }

    @Test
    @DisplayName("저장된 문장의 DB Source 로 Universe 를 정하지 못하면 실행하는 사람의 Universe 로 내려가지 않고 실행하지 않는다")
    void unresolvableUniverseRefusesInsteadOfFallingBackToTheRunnersUniverse() {
        when(settings.universeIdOf(USER)).thenReturn(OTHER_UNIVERSE);
        String ambiguous = "이 DbSource 를 Universe 2 개가 씁니다 — 되짚기로는 지목할 수 없습니다.";
        doThrow(new BusinessException(ExceptionMessage.INVALID_INPUT, ambiguous))
                .when(universeService).universeIdForDbConnection(pg.getId());

        assertThatThrownBy(() -> run(FEDERATION_SQL)).isInstanceOf(BusinessException.class).hasMessageContaining(ambiguous);
        assertThat(gated).isEmpty();
    }

    @Test
    @DisplayName("한 조각을 table 거부가 막으면 조각 거부로 접히지 않고 열 권한 등급으로, 그 table 이름 없이 나간다")
    void tableRefusalOfOnePieceKeepsItsGradeAndNamesNoTable() {
        denied.add("customers");

        AccessRefusalException refusal = catchThrowableOfType(() -> run(FEDERATION_SQL), AccessRefusalException.class);

        assertThat(refusal).isNotNull();
        assertThat(refusal.getCode()).isEqualTo("access_column_denied");
        assertThat(refusal.getMessage()).isEqualTo(CLOSED).doesNotContain("customers");
    }

    @Test
    @DisplayName("한 조각에 걸린 Access Rule 은 합친 결과가 규칙 안에서 계산됐다는 사실과 그 규칙으로 남는다")
    void accessRuleOnOnePieceMarksTheResult() {
        ruled.add("customers");

        FederationQueryExecutor.ShapedStream stream = run(FEDERATION_SQL).stream();
        assertThat(stream.accessApplied()).isTrue();
        assertThat(stream.accessRules()).extracting(AccessShaper.AppliedRule::semanticTable).containsExactly("customers");
    }

    @Test
    @DisplayName("나눠 돈 문장도 조각이 겪은 변환을 한 목록으로 돌려준다 — 저장된 문장이 실행에서 무엇이 됐는지 보여 줄 수 있다")
    void rewritesOfEveryPieceComeBackAsOneList() {
        ruled.add("customers");

        FederationQueryExecutor.ShapedStream stream = run(FEDERATION_SQL).stream();

        assertThat(stream.rewrites()).containsExactly(ExecutionRewrite.accessRule("customers_id > 0", "customers"));
    }

    @Test
    @DisplayName("조각이 읽은 민감 컬럼은 합친 결과에서 일반 사용자에게 가려진다 — 계보를 잇지 못한 컬럼도 가린다")
    void sensitiveColumnReadByAPieceIsMaskedInTheResult() {
        lenient().when(shaper.userCatalog()).thenReturn(
                new SensitiveMasker.Catalog(Map.of("grade", MaskFormat.FULL), Set.of("grade", "cust_id", "amt")));

        Map<Integer, MaskFormat> userMask = run(FEDERATION_SQL).stream().userMask();

        assertThat(userMask).containsKey(0);
    }

    @Test
    @DisplayName("조각이 함수로 민감 컬럼을 품은 결과 컬럼은 첫 인자가 평문이어도 통째로 가려진다 — 단일 소스 문장과 같은 판정")
    void aPieceColumnWhoseFunctionCarriesASensitiveColumnIsMaskedWhole() {
        lenient().when(shaper.userCatalog()).thenReturn(new SensitiveMasker.Catalog(
                Map.of("jumin_no", MaskFormat.FULL), Set.of("cust_id", "nick_name", "jumin_no", "amt")));
        lenient().when(shaper.operatorCatalog()).thenReturn(new SensitiveMasker.Catalog(
                Map.of("jumin_no", MaskFormat.FULL), Set.of("cust_id", "nick_name", "jumin_no", "amt")));

        FederationQueryExecutor.ShapedStream stream = run("""
                WITH o AS (SELECT cust_id, amt FROM orders),
                     c AS (SELECT cust_id, COALESCE(nick_name, jumin_no) AS who FROM customers)
                SELECT c.who, o.amt FROM o JOIN c ON o.cust_id = c.cust_id::BIGINT ORDER BY o.amt
                """).stream();

        assertThat(stream.userMask()).containsEntry(0, MaskFormat.FULL);
        assertThat(stream.operatorMask()).containsEntry(0, MaskFormat.FULL);
    }

    @Test
    @DisplayName("Masking 판정을 싣지 않은 관문을 지난 조각의 컬럼은 평문 컬럼 이름을 달았어도 되짚지 못한 것으로 남는다")
    void aPieceWithoutAMaskingJudgmentLeavesItsColumnsUntraced() {
        String sql = """
                WITH o AS (SELECT cust_id, amt FROM orders),
                     c AS (SELECT cust_id, COALESCE(nick_name, jumin_no) AS nick_name FROM customers)
                SELECT c.nick_name, o.amt FROM o JOIN c ON o.cust_id = c.cust_id::BIGINT
                """;
        FederationSqlRunner.Prepared prepared = runner.prepare(sql, VERSION).orElseThrow();

        FederationSqlRunner.Streamed streamed = runner.runStreaming(prepared, VERSION, USER, WF, "이 SQL",
                (piece, start) -> {
                    SqlAnalyzer.Analysis a = SqlAnalyzer.analyze(piece, "postgres", null, false);
                    return new FederationSqlRunner.Gated(ExecutableSqlFixtures.of(piece), start,
                            tablesIn(piece).iterator().next(), null, a.lineageAliasTrace(), a.selectSourceTables(),
                            null, List.of(), false);
                }, new SqlExecutor.RowBatchHandler() {
                    @Override
                    public void onHeader(List<ColumnHeader> columns) {
                    }

                    @Override
                    public void onBatch(List<Object[]> batch) {
                    }
                });

        assertThat(streamed.maskingTrace()).containsEntry("nick_name", "").containsEntry("amt", "");
    }

    @Test
    @DisplayName("가린 컬럼을 읽은 조각을 DB 가 거부하면 원본 값이 실린 오류 원문 없이 SQLState 만 나간다")
    void aPieceRefusedOnAMaskedColumnCarriesNoDbText() {
        maskJuminNo();
        SQLException conversion = new SQLException("invalid input syntax for type integer: \"900101-1234567\"", "22P02");
        doThrow(new StatementRefusedException(conversion.getMessage(), conversion)).when(sqlExecutor)
                .executeForFederationStreaming(any(ExecutableSql.class), eq(oracle), anyString(), anyString(), anyInt(),
                        any(), any());

        assertThatThrownBy(() -> run("""
                WITH o AS (SELECT cust_id, amt FROM orders),
                     c AS (SELECT cust_id, CAST(jumin_no AS INTEGER) AS who FROM customers)
                SELECT c.who, o.amt FROM o JOIN c ON o.cust_id = c.cust_id::BIGINT
                """)).isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.INVALID_INPUT))
                .hasMessageContaining("22P02").hasMessageNotContaining("900101");
    }

    @Test
    @DisplayName("행을 거르는 Access Rule 이 걸린 조각을 DB 가 거부하면 권한 밖 행의 값이 실린 오류 원문 없이 SQLState 만 나간다")
    void aPieceRefusedUnderARowRuleCarriesNoDbText() {
        SQLException conversion = new SQLException("invalid input syntax for type integer: \"OUTSIDE\"", "22P02");
        doThrow(new StatementRefusedException(conversion.getMessage(), conversion)).when(sqlExecutor)
                .executeForFederationStreaming(any(ExecutableSql.class), eq(oracle), anyString(), anyString(), anyInt(),
                        any(), any());

        assertThatThrownBy(() -> run(FEDERATION_SQL)).hasMessageContaining("OUTSIDE");

        ruled.add("customers");
        assertThatThrownBy(() -> run(FEDERATION_SQL)).isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.INVALID_INPUT))
                .hasMessageContaining("22P02").hasMessageNotContaining("OUTSIDE");
    }

    @Test
    @DisplayName("가린 컬럼을 읽은 조각의 조합이 형변환에서 실패하면 원본 값 없이 오류 종류만, 이름 오류면 원문이 나간다")
    void anAssemblyOverAMaskedColumnCarriesNoConversionText() {
        maskJuminNo();
        String pieces = """
                WITH o AS (SELECT cust_id, amt FROM orders),
                     c AS (SELECT cust_id, jumin_no AS who FROM customers)
                """;

        assertThatThrownBy(() -> run(pieces
                + "SELECT CAST(c.who AS INTEGER) AS n, o.amt FROM o JOIN c ON o.cust_id = c.cust_id::BIGINT"))
                .isInstanceOf(FederationSqlRunner.AssemblyFailed.class)
                .hasMessageContaining("Conversion Error").hasMessageNotContaining("kim")
                .hasMessageNotContaining("900101");
        assertThatThrownBy(() -> run(pieces
                + "SELECT c.no_such, o.amt FROM o JOIN c ON o.cust_id = c.cust_id::BIGINT"))
                .hasMessageContaining("no_such");
    }

    @Test
    @DisplayName("조각의 DB 가 그 조각이 가린 컬럼을 없다고 하면 열 권한 등급으로, 다른 조각만 가린 이름이면 DB 의 실패 그대로 나간다")
    void aHiddenColumnAPieceDbReportsMissingIsAColumnDenial() {
        SQLException missing = new SQLException("ERROR: column \"grade\" does not exist", "42703");
        doThrow(new StatementRefusedException(missing.getMessage(), missing)).when(sqlExecutor)
                .executeForFederationStreaming(any(ExecutableSql.class), eq(oracle), anyString(), anyString(), anyInt(),
                        any(), any());

        hidden.put("orders", "grade");
        assertThatThrownBy(() -> run(FEDERATION_SQL)).isInstanceOf(FederationSqlRunner.ExtractionRefused.class);

        hidden.put("customers", "grade");
        AccessRefusalException refusal = catchThrowableOfType(() -> run(FEDERATION_SQL), AccessRefusalException.class);
        assertThat(refusal).isNotNull();
        assertThat(refusal.getCode()).isEqualTo("access_column_denied");
        assertThat(refusal.getMessage()).contains("'customers'").contains("'grade'");
    }

    @Test
    @DisplayName("조합 문장이 조각이 가린 컬럼을 짚으면 열 권한 등급으로, 가리지 않은 이름이면 조합 실패로 나간다")
    void aHiddenColumnTheAssemblyReferencesIsAColumnDenial() {
        hidden.put("customers", "phone");
        String pieces = "WITH o AS (SELECT cust_id, amt FROM orders), c AS (SELECT cust_id, grade FROM customers)\n";
        String join = " FROM o JOIN c ON o.cust_id = c.cust_id::BIGINT";

        assertThatThrownBy(() -> run(pieces + "SELECT c.phone, o.amt" + join))
                .isInstanceOfSatisfying(AccessRefusalException.class,
                        e -> assertThat(e.getCode()).isEqualTo("access_column_denied"));
        assertThatThrownBy(() -> run(pieces + "SELECT c.no_such, o.amt" + join))
                .isInstanceOf(FederationSqlRunner.AssemblyFailed.class);
    }

    private void maskJuminNo() {
        when(shaper.userCatalog()).thenReturn(new SensitiveMasker.Catalog(
                Map.of("jumin_no", MaskFormat.FULL), Set.of("cust_id", "jumin_no", "amt")));
    }

    @Test
    @DisplayName("호출한 workflow 가 들고 있던 적재는 그대로 남는다")
    void callerLoadsSurvive() {
        substrate.materialize(WF, "federation_orders", ordersRows());

        run(FEDERATION_SQL);

        assertThat(substrate.loadedNames(WF)).contains("federation_orders");
    }

    @Test
    @DisplayName("나눌 수 없는 꼴로 두 소스를 읽으면 그 까닭이 거부 사유에 붙는다")
    void unsplittableCrossSourceStatementSaysWhy() {
        // 소스별 CTE 가 없어 나눠 볼 것조차 없던 꼴도 까닭을 말한다 — 저장된 문장은 "따로 묻고 합치라" 를 따를 수 없다.
        assertThatThrownBy(() -> run("SELECT c.grade, o.amt FROM orders o JOIN customers c ON o.cust_id = c.cust_id"))
                .hasMessageContaining("소스가 갈렸습니다.")
                .hasMessageContaining("나눌 수 없습니다")
                .hasMessageContaining("orders").hasMessageContaining("customers")
                .hasMessageContaining("CTE");
        assertThatThrownBy(() -> run("""
                WITH o AS (SELECT cust_id, amt FROM orders), c AS (SELECT o.cust_id FROM customers JOIN o ON 1 = 1)
                SELECT * FROM c"""))
                .hasMessageContaining("나눌 수 없습니다");
    }

    @Test
    @DisplayName("CTE 이름이 적재 이름 꼴이어도 한 DB Source 만 읽는 문장은 나뉘지 않고 통째로 그 소스의 관문을 지난다")
    void loadNamedCtesOverOneSourceRunWhole() {
        String sql = "WITH federation_orders AS (SELECT cust_id, amt FROM orders)\n"
                + "SELECT cust_id, SUM(amt) AS total FROM federation_orders GROUP BY cust_id";

        run(sql);

        assertThat(gated).containsExactly(sql);
    }

    @Test
    @DisplayName("분석을 위해 한 DB Source 를 적재한 답을 저장한 문장 — 조합 문장이 분포 함수를 불러 나뉘고, 함수는 DuckDB 에서 계산한다")
    void savedOneSourceAnswerCallingADistributionFunctionIsSplit() {
        Ran ran = run("""
                WITH federation_orders AS (SELECT cust_id, amt FROM orders)
                SELECT cust_id, ROUND(normal_cdf(0), 2) AS p FROM federation_orders GROUP BY cust_id ORDER BY cust_id
                """);

        assertThat(ran.rows()).containsExactly(List.of(1L, 0.5), List.of(2L, 0.5));
        assertThat(gated).containsExactly("SELECT cust_id, amt FROM orders");
    }

    @Test
    @DisplayName("사람이 이름 지은 CTE 로 한 DB Source 만 읽는 문장은 나뉘지 않고 통째로 그 소스의 관문을 지난다")
    void ownCtesOverOneSourceRunWhole() {
        String sql = "WITH o AS (SELECT cust_id, amt FROM orders) SELECT cust_id, SUM(amt) AS total FROM o GROUP BY cust_id";

        run(sql);

        assertThat(gated).containsExactly(sql);
    }
}
