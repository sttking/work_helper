package com.daquv.quvi.service.federation.federationsql;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.DbRefusalText;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.RefusedBeforeExecutionException;
import com.daquv.quvi.exception.StatementRefusedException;
import com.daquv.quvi.fixture.BeanProviders;
import com.daquv.quvi.fixture.SqlAnalysisFixtures;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.federation.FederationQueryExecutor;
import com.daquv.quvi.service.federation.FederationSliceSink;
import com.daquv.quvi.service.federation.FederationSubstrate;
import com.daquv.quvi.service.federation.LoadLineageRegistry;
import com.daquv.quvi.service.sl.SqlSourceRouter;
import com.daquv.quvi.service.sl.codemapping.CodeMappingLoader;
import com.daquv.quvi.service.sl.codemapping.CodeMappingService;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier;
import com.daquv.quvi.service.sl.retrieval.JoinAdjacencyIndexLoader;
import com.daquv.quvi.service.sql.ExecutableSql;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlRequest;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.analyze.AnalysisFixtures;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService.AnalyzeSqlResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: boundary — source 를 걸치는 gold 가 실제 DuckDB substrate 까지 한 문장으로 돈다. 조각은 자기 source 의 방언
 * 그대로 그 source 로 나가 타입을 지닌 채 적재되고, 바깥 문장은 DuckDB 문법 그대로 적재된 이름을 읽는다. CTE 로 쓰든 FROM
 * 절 서브쿼리로 쓰든 같다. source 의 실행과 Semantic Layer 관문만 대체했고, 적재·조합·정리는 실물이다.
 *
 * Rule: TI-I87, FED-I19, QB-I5, SX-C2
 */
class FederationSqlRunnerTest {

    private static final String USER = "u-1";
    private static final String WF = "wf-gold";
    private static final Long VERSION = 7L;
    private static final Set<String> MODELS = Set.of("orders", "customers");

    // 소스 하나는 PostgreSQL(orders), 다른 하나는 Oracle(customers) — 방언이 다르다.
    private final DbSource pg = ConnectionFixtures.createPostgresConnection();
    private final DbSource oracle = ConnectionFixtures.createOracleConnection();

    private FederationSubstrate substrate;
    private final SqlExecutor sqlExecutor = mock(SqlExecutor.class);
    private final SqlSourceRouter sourceRouter = mock(SqlSourceRouter.class);
    private final SemanticSqlGateway gateway = mock(SemanticSqlGateway.class);
    private final UniverseService universeService = mock(UniverseService.class);
    // 등록된 Code Mapping 이 없으면 역매핑은 아무것도 덮지 않는다 — 라벨을 보는 테스트만 사전을 등록한다.
    private final CodeMappingService codeMappingService = mock(CodeMappingService.class);

    /** 문장별로 정해 둔 결과 — 없으면 연결의 기본 표다. */
    private final Map<String, SqlResult> resultFor = new ConcurrentHashMap<>();

    /** source 로 실제 나간 문장 — 연결 id 별. */
    private final Map<Long, List<String>> sentTo = new ConcurrentHashMap<>();

    /** 있으면 추출마다 이것이 풀리기를 잠깐 기다리고, 풀렸는지를 {@link #releasedDuringExtraction} 에 남긴다. */
    private volatile CountDownLatch extractionAwaits;
    private final List<Boolean> releasedDuringExtraction = new CopyOnWriteArrayList<>();

    private FederationSqlRunner runner;

    @BeforeEach
    void setUp() {
        wire(100_000);

        lenient().when(sourceRouter.reservedNames(VERSION)).thenReturn(MODELS);
        lenient().when(sourceRouter.route(any(), any())).thenAnswer(inv -> routeOf(inv.getArgument(1)));
        lenient().when(universeService.dbConnectionForBinding(1L)).thenReturn(Optional.of(pg));
        lenient().when(universeService.dbConnectionForBinding(2L)).thenReturn(Optional.of(oracle));
        // 관문은 원문을 그대로 통과시키고 route 만 채운다 — 후처리의 내용이 이 테스트의 관심사가 아니다.
        lenient().when(gateway.rewrite(any())).thenAnswer(inv -> {
            String sql = ((SemanticSqlRequest) inv.getArgument(0)).sql();
            return new SemanticSqlGateway.Rewritten(sql, null, List.of(), List.of(), Map.of(), Map.of(),
                    Set.of(), null, routeOf(tablesIn(sql)), null);
        });
        lenient().when(gateway.toExecutable(any(), any())).thenAnswer(inv ->
                ExecutableSqlFixtures.executable(((SemanticSqlGateway.Rewritten) inv.getArgument(0)).sql()));
        lenient().when(sqlExecutor.executeForFederationStreaming(any(ExecutableSql.class), any(DbSource.class),
                anyString(), anyString(), anyInt(), any(), any())).thenAnswer(inv -> {
            DbSource to = inv.getArgument(1);
            CountDownLatch awaited = extractionAwaits;
            if (awaited != null) {
                releasedDuringExtraction.add(awaited.await(5, TimeUnit.SECONDS));
            }
            sentTo.computeIfAbsent(to.getId(), k -> new ArrayList<>()).add(inv.getArgument(0).toString());
            SqlResult produced = resultFor.getOrDefault(inv.getArgument(0).toString(),
                    to == pg ? ordersRows() : customersRows());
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

    /** substrate 와 runner 를 그 보관 한도로 새로 짓는다 — 앞서 지은 substrate 는 닫는다. */
    private void wire(int sliceMaxRows) {
        if (substrate != null) {
            substrate.shutdown();
        }
        substrate = new FederationSubstrate(new LoadLineageRegistry(),
                FederationSubstrate.Settings.builder().sliceMaxRows(sliceMaxRows).build());
        FederationQueryExecutor federation = new FederationQueryExecutor(
                sqlExecutor, substrate, SqlAnalysisFixtures.duckdbAnalyzers(), null, null, null,
                substrate.lineage(), BeanProviders.absent(), BeanProviders.absent());
        ReverseCodeMappingApplier applier = new ReverseCodeMappingApplier(
                new CodeMappingLoader(codeMappingService), mock(JoinAdjacencyIndexLoader.class));
        runner = new FederationSqlRunner(federation, substrate, sourceRouter, universeService, applier,
                gateway);
    }

    // orders: cust_id 는 정수
    private static SqlResult ordersRows() {
        return new SqlResult(
                List.of(new ColumnHeader("cust_id", ColumnType.BIGINT), new ColumnHeader("amt", ColumnType.BIGINT)),
                List.<Object[]>of(new Object[]{1L, 100L}, new Object[]{1L, 50L}, new Object[]{2L, 70L},
                        new Object[]{3L, 5L}));
    }

    // customers: cust_id 는 문자열(소스마다 키 타입이 다르다)
    private static SqlResult customersRows() {
        return new SqlResult(
                List.of(new ColumnHeader("cust_id", ColumnType.VARCHAR), new ColumnHeader("grade", ColumnType.VARCHAR)),
                List.<Object[]>of(new Object[]{"1", "gold"}, new Object[]{"2", "silver"}, new Object[]{"3", "gold"}));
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

    // orders 는 소스 1, customers 는 소스 2 — 둘을 함께 읽으면 갈린 것이다.
    private static SqlSourceRouter.Route routeOf(Set<String> models) {
        Set<Long> sources = new LinkedHashSet<>();
        for (String m : models) {
            sources.add(m.equalsIgnoreCase("orders") ? 1L : 2L);
        }
        if (sources.isEmpty()) {
            return new SqlSourceRouter.Route(null, List.of(), null);
        }
        if (sources.size() > 1) {
            return new SqlSourceRouter.Route(null, List.copyOf(models), "소스가 갈렸습니다.");
        }
        return new SqlSourceRouter.Route(sources.iterator().next(), List.copyOf(models), null);
    }

    private SqlResult runGold(String gold) {
        FederationSqlRunner.Prepared prepared = runner.prepare(gold, VERSION).orElseThrow();
        return runner.run(prepared, VERSION, USER, WF, "Gold", this::gate, true).result();
    }

    // 관문은 원문을 그대로 통과시킨다 — 후처리의 내용이 이 테스트의 관심사가 아니다.
    private FederationSqlRunner.Gated gate(String sql, DbSource connection) {
        SemanticSqlRequest request = SemanticSqlRequest.builder().sql(sql).connection(connection).build();
        SemanticSqlGateway.Rewritten rewritten = gateway.rewrite(request);
        return new FederationSqlRunner.Gated(gateway.toExecutable(rewritten, request).sql(), connection,
                null, null, null, null, null, List.of(), false);
    }

    private static List<List<Object>> table(SqlResult r) {
        List<List<Object>> out = new ArrayList<>();
        for (Object[] row : r.rows()) {
            out.add(new ArrayList<>(Arrays.asList(row)));
        }
        return out;
    }

    // 바깥 문장: 소스 사이 키 타입을 CAST 로 맞추고, DuckDB 전용 문법(GROUP BY ALL, ::)을 쓴다.
    private static final String OUTER_ON = "o.cust_id = c.cust_id::BIGINT";

    @Test
    @DisplayName("CTE 로 쓴 gold — 조각은 각자 방언 그대로 자기 source 로 나가고 바깥 문장은 DuckDB 에서 돈다")
    void cteGoldRunsEndToEnd() {
        SqlResult result = runGold("""
                WITH o AS (SELECT cust_id, amt::numeric AS amt FROM orders WHERE ordered_at >= DATE '2026-01-01'),
                     c AS (SELECT cust_id, grade FROM customers WHERE ROWNUM <= 100)
                SELECT c.grade, SUM(o.amt)::BIGINT AS total FROM o JOIN c ON %s GROUP BY ALL ORDER BY c.grade
                """.formatted(OUTER_ON));

        assertThat(table(result)).containsExactly(List.of("gold", 155L), List.of("silver", 70L));
        assertThat(sentTo.get(1L)).containsExactly(
                "SELECT cust_id, amt::numeric AS amt FROM orders WHERE ordered_at >= DATE '2026-01-01'");
        assertThat(sentTo.get(2L)).containsExactly("SELECT cust_id, grade FROM customers WHERE ROWNUM <= 100");
    }

    @Test
    @DisplayName("조각마다 제 source 의 방언을 받아 고치고 조각이 아닌 자리는 그대로 둔다")
    void rewriteFragmentsHandsEachPieceItsOwnSourcesDialect() {
        String sql = """
                WITH o AS (SELECT cust_id FROM orders),
                     c AS (SELECT cust_id FROM customers)
                SELECT COUNT(*) FROM o JOIN c ON o.cust_id = c.cust_id::BIGINT""";
        List<String> seen = new ArrayList<>();

        Optional<String> rewritten = runner.rewriteFragments(sql, VERSION, (fragment, dialect) -> {
            seen.add(dialect + ": " + fragment);
            return fragment + " /*" + dialect + "*/";
        });

        assertThat(seen).containsExactly("postgres: SELECT cust_id FROM orders", "oracle: SELECT cust_id FROM customers");
        assertThat(rewritten).contains("""
                WITH o AS (SELECT cust_id FROM orders /*postgres*/),
                     c AS (SELECT cust_id FROM customers /*oracle*/)
                SELECT COUNT(*) FROM o JOIN c ON o.cust_id = c.cust_id::BIGINT""");
    }

    @Test
    @DisplayName("나눠 돌 문장이 아니면 고칠 조각이 없다")
    void rewriteFragmentsIsEmptyForASingleSourceStatement() {
        assertThat(runner.rewriteFragments("SELECT cust_id FROM orders", VERSION, (f, d) -> f)).isEmpty();
    }

    @Test
    @DisplayName("FROM 절 서브쿼리로 쓴 gold 도 같은 결과가 나온다")
    void subqueryGoldRunsEndToEnd() {
        SqlResult result = runGold("""
                SELECT c.grade, SUM(o.amt)::BIGINT AS total
                FROM (SELECT cust_id, amt::numeric AS amt FROM orders WHERE ordered_at >= DATE '2026-01-01') o
                JOIN (SELECT cust_id, grade FROM customers WHERE ROWNUM <= 100) c ON %s
                GROUP BY ALL ORDER BY c.grade
                """.formatted(OUTER_ON));

        assertThat(table(result)).containsExactly(List.of("gold", 155L), List.of("silver", 70L));
        assertThat(sentTo.get(1L)).containsExactly(
                "SELECT cust_id, amt::numeric AS amt FROM orders WHERE ordered_at >= DATE '2026-01-01'");
        assertThat(sentTo.get(2L)).containsExactly("SELECT cust_id, grade FROM customers WHERE ROWNUM <= 100");
    }

    @Test
    @DisplayName("두 source 를 읽는 CTE 안의 서브쿼리도 각자 자기 source 로 나간다")
    void subqueriesInsideASpanningCteRunOnTheirOwnSources() {
        SqlResult result = runGold("""
                WITH j AS (
                  SELECT c.grade, o.amt
                  FROM (SELECT cust_id, amt FROM orders) o JOIN (SELECT cust_id, grade FROM customers) c ON %s)
                SELECT grade, SUM(amt)::BIGINT AS total FROM j GROUP BY ALL ORDER BY grade
                """.formatted(OUTER_ON));

        assertThat(table(result)).containsExactly(List.of("gold", 155L), List.of("silver", 70L));
        assertThat(sentTo.get(1L)).containsExactly("SELECT cust_id, amt FROM orders");
        assertThat(sentTo.get(2L)).containsExactly("SELECT cust_id, grade FROM customers");
    }

    @Test
    @DisplayName("IN 서브쿼리 자리의 조각도 적재된 표로 읽는다")
    void subqueryInInPositionIsReadFromTheLoad() {
        resultFor.put("SELECT cust_id FROM customers WHERE grade <> 'silver'", new SqlResult(
                List.of(new ColumnHeader("cust_id", ColumnType.VARCHAR)),
                List.<Object[]>of(new Object[]{"1"}, new Object[]{"3"})));

        SqlResult result = runGold("""
                SELECT o.cust_id, o.amt FROM (SELECT cust_id, amt FROM orders) o
                WHERE CAST(o.cust_id AS VARCHAR) IN (SELECT cust_id FROM customers WHERE grade <> 'silver')
                ORDER BY o.cust_id, o.amt
                """);

        assertThat(table(result)).containsExactly(List.of(1L, 50L), List.of(1L, 100L), List.of(3L, 5L));
        assertThat(sentTo.get(2L)).containsExactly("SELECT cust_id FROM customers WHERE grade <> 'silver'");
    }

    // 나눈 실행은 자기 범위에 적재하므로 workflowId 로는 그 범위를 볼 수 없다 — substrate 에 열린 범위가 남았는지 본다.
    @SuppressWarnings("unchecked")
    private Set<String> openScopes() {
        return ((Map<String, ?>) ReflectionTestUtils.getField(substrate, "connections")).keySet();
    }

    @Test
    @DisplayName("gold 한 번이 끝나면 적재는 걷힌다")
    void loadsAreClearedWhenTheGoldEnds() {
        runGold("""
                SELECT c.grade FROM (SELECT cust_id FROM orders) o
                JOIN (SELECT cust_id, grade FROM customers) c ON %s
                """.formatted(OUTER_ON));

        assertThat(openScopes()).isEmpty();
    }

    // 2026-12-03 — substrate 의 external access 차단은 sniff_csv 를 막지 않는데, Federation SQL 의 조합 문장은 읽기 전용 판정
    // 없이 substrate 에서 돌아 로컬 파일의 존재와 열 이름이 결과로 나갈 수 있었다 (#8889).
    @Test
    @DisplayName("조합 문장이 로컬 파일을 읽는 함수를 부르면 조각을 하나도 내보내지 않고 거절한다 — 어느 실행 경로로 와도")
    void anAssemblyReadingALocalFileIsRefusedBeforeAnyPieceRuns(@TempDir Path dir) throws Exception {
        Path csv = Files.writeString(dir.resolve("export.csv"), "customer_secret_col,amount\n1,2\n");
        String sql = """
                SELECT s.Columns FROM (SELECT cust_id FROM orders) o
                JOIN (SELECT cust_id, grade FROM customers) c ON %s, sniff_csv('%s') s
                """.formatted(OUTER_ON, csv);
        FederationSqlRunner.Prepared prepared = runner.prepare(sql, VERSION).orElseThrow();

        assertThatThrownBy(() -> runGold(sql)).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.INVALID_INPUT))
                .hasMessageNotContaining("customer_secret_col");
        assertThatThrownBy(() -> runner.runInto(prepared, VERSION, USER, WF, "이 SQL", this::gateWithLineage,
                (lineage, assemblySql, fragmentSql) -> {
                    throw new AssertionError("조합 문장이 실행됐다");
                })).isInstanceOf(FederationSqlRunner.AssemblyCompileFailed.class)
                .hasMessageNotContaining("customer_secret_col");
        assertThat(sentTo).isEmpty();
        assertThat(openScopes()).isEmpty();
    }

    @Test
    @DisplayName("gold 는 자기 범위에 적재한다 — 같은 workflow 가 들고 있는 적재는 이름이 겹쳐도 그대로 남는다")
    void goldLeavesTheWorkflowsOwnLoadsAlone() {
        substrate.materialize(WF, "piece_1", new SqlResult(
                List.of(new ColumnHeader("kept", ColumnType.VARCHAR)), List.<Object[]>of(new Object[]{"agent"})));

        SqlResult result = runGold("""
                SELECT c.grade, SUM(o.amt)::BIGINT AS total
                FROM (SELECT cust_id, amt FROM orders) o
                JOIN (SELECT cust_id, grade FROM customers) c ON %s
                GROUP BY ALL ORDER BY c.grade
                """.formatted(OUTER_ON));

        assertThat(table(result)).containsExactly(List.of("gold", 155L), List.of("silver", 70L));
        assertThat(substrate.loadedNames(WF)).containsExactly("piece_1");
        assertThat(table(substrate.query(WF, "SELECT kept FROM piece_1"))).containsExactly(List.of("agent"));
        assertThat(openScopes()).containsExactly(WF);
    }

    @Test
    @DisplayName("바깥 문장의 오류는 서버 사건으로 올라가 원문이 본문 문구에 실리지 않고 적재도 걷힌다")
    void outerStatementErrorIsAServerIncidentAndLoadsAreCleared() {
        assertThatThrownBy(() -> runGold("""
                SELECT c.no_such_column FROM (SELECT cust_id FROM orders) o
                JOIN (SELECT cust_id, grade FROM customers) c ON %s
                """.formatted(OUTER_ON)))
                .isInstanceOfSatisfying(FederationSqlRunner.AssemblyFailed.class, e -> {
                    assertThat(e.getHttpStatus().is5xxServerError()).isTrue();
                    assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.INTERNAL_ERROR);
                    assertThat(e.getMessage()).contains("Gold 를 실행할 수 없습니다");
                    // 조합 문장을 agent 가 쓴 호출자는 이 원문을 고칠 입력으로 돌려준다.
                    assertThat(e.failure().getKind())
                            .isEqualTo(FederationQueryExecutor.FederationException.Kind.ASSEMBLY_FAILED);
                    assertThat(e.failure().getMessage()).contains("no_such_column");
                });
        assertThat(openScopes()).isEmpty();
    }

    @Test
    @DisplayName("조각 추출이 연결·전송으로 실패하면 서버 사건이고, DB 가 조각을 거부하면 사유가 그대로 가는 거절이다")
    void extractionFailureIsAnIncidentUnlessTheDatabaseRefusedTheStatement() {
        String gold = "SELECT c.grade FROM (SELECT cust_id FROM orders) o JOIN (SELECT cust_id, grade FROM customers) c ON "
                + OUTER_ON;
        lenient().when(sqlExecutor.executeForFederationStreaming(any(ExecutableSql.class), eq(oracle),
                anyString(), anyString(), anyInt(), any(), any()))
                .thenThrow(new RuntimeException("Connection refused: 10.0.0.7:1521"));

        assertThatThrownBy(() -> runGold(gold)).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.INTERNAL_ERROR));

        lenient().when(sqlExecutor.executeForFederationStreaming(any(ExecutableSql.class), eq(oracle),
                anyString(), anyString(), anyInt(), any(), any()))
                .thenThrow(new StatementRefusedException("Query Execution Failed: invalid identifier GRADE", null));

        assertThatThrownBy(() -> runGold(gold)).isInstanceOfSatisfying(BusinessException.class, e -> {
            assertThat(e.getHttpStatus().is4xxClientError()).isTrue();
            assertThat(e.getMessage()).contains("invalid identifier GRADE");
            assertThat(e).hasNoCause();
            assertThat(DbRefusalText.loggableShape(e)).isNotNull();
        });
    }

    @Test
    @DisplayName("조각이 보관 한도를 넘으면 그 조각과 넘은 행 수를 말하고, 나눈 실행에 없는 조회 결과·다음 문장은 말하지 않는다")
    void anOverBudgetPieceNamesItselfAndTheOverrunWithoutPromisingAQueryResult() {
        wire(3);

        assertThatThrownBy(() -> runGold("""
                SELECT c.grade FROM (SELECT cust_id FROM orders) o JOIN (SELECT cust_id, grade FROM customers) c ON %s
                """.formatted(OUTER_ON)))
                .isInstanceOfSatisfying(FederationSqlRunner.SliceRefused.class, e -> assertThat(e.getMessage())
                        .contains("Gold 에서 orders 을(를) 읽는 조각", "4행으로 보관 한도 3행을 1행 넘어", "조건을 더 좁혀")
                        .doesNotContain("조회 결과", "다음 문장"));
        assertThat(openScopes()).isEmpty();
    }

    @Test
    @DisplayName("관문이 서브쿼리 조각을 거부하면 지어낸 조각 이름만이 아니라 그 조각이 읽는 table 로 짚는다")
    void aGateRefusalNamesTheTablesThePieceReads() {
        FederationSqlRunner.Prepared prepared = runner.prepare("""
                SELECT c.grade FROM (SELECT cust_id FROM orders) o JOIN (SELECT cust_id, grade FROM customers) c ON %s
                """.formatted(OUTER_ON), VERSION).orElseThrow();

        assertThatThrownBy(() -> runner.run(prepared, VERSION, USER, WF, "Gold", (sql, connection) -> {
            if (sql.contains("customers")) {
                throw new FederationSqlRunner.Refused("접근할 수 없는 table 입니다.");
            }
            return gate(sql, connection);
        }, true))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getMessage())
                        .contains("Gold 에서 customers 을(를) 읽는 조각", "접근할 수 없는 table 입니다."));
        assertThat(openScopes()).isEmpty();
    }

    @Test
    @DisplayName("관문의 실행 전 거절은 조각 이름을 붙여도 실행 전 거절로 남고, 그 밖의 관문 실패는 거절이 되지 않는다")
    void aPieceRefusedBeforeExecutionStaysARefusalUnderThePieceName() {
        FederationSqlRunner.Prepared prepared = runner.prepare("""
                SELECT c.grade FROM (SELECT cust_id FROM orders) o JOIN (SELECT cust_id, grade FROM customers) c ON %s
                """.formatted(OUTER_ON), VERSION).orElseThrow();

        RefusedBeforeExecutionException readOnly = new RefusedBeforeExecutionException(ExceptionMessage.INVALID_INPUT,
                "Only read-only queries are allowed.");
        assertThatThrownBy(() -> runner.run(prepared, VERSION, USER, WF, "Gold", (sql, connection) -> {
            if (sql.contains("customers")) {
                throw new FederationSqlRunner.Refused(readOnly.getMessage(), readOnly);
            }
            return gate(sql, connection);
        }, true))
                .isInstanceOfSatisfying(RefusedBeforeExecutionException.class, e -> assertThat(e.getMessage())
                        .contains("Gold 에서 customers 을(를) 읽는 조각", "Only read-only queries are allowed."));

        BusinessException notARefusal = new BusinessException(ExceptionMessage.DB_CONNECTION_FAILED);
        assertThatThrownBy(() -> runner.run(prepared, VERSION, USER, WF, "Gold", (sql, connection) -> {
            if (sql.contains("customers")) {
                throw new FederationSqlRunner.Refused(notARefusal.getMessage(), notARefusal);
            }
            return gate(sql, connection);
        }, true))
                .isInstanceOf(BusinessException.class)
                .isNotInstanceOf(RefusedBeforeExecutionException.class);
        assertThat(openScopes()).isEmpty();
    }

    // 조합 문장의 grade 는 적재 c 의 grade 이고, 그 뒤는 고객 table 의 물리 컬럼 GRADE_CD 다.
    private static final String LABELED_GOLD = """
            WITH o AS (SELECT cust_id, amt FROM orders),
                 c AS (SELECT cust_id, grade FROM customers)
            SELECT c.grade, SUM(o.amt)::BIGINT AS total FROM o JOIN c ON %s GROUP BY ALL ORDER BY c.grade
            """.formatted(OUTER_ON);

    private void registerGradeLabels() {
        Map<String, Map<String, String>> reverse = new LinkedHashMap<>();
        reverse.put("GRADE_CD", new LinkedHashMap<>(Map.of("gold", "우수", "silver", "일반")));
        when(codeMappingService.loadReversedCodeMappingsByVersion(VERSION)).thenReturn(reverse);
    }

    // 관문이 계보 재료를 싣는다 — customers 조각의 컬럼이 어느 물리 컬럼에서 왔는지.
    private FederationSqlRunner.Gated gateWithLineage(String sql, DbSource connection) {
        FederationSqlRunner.Gated plain = gate(sql, connection);
        if (!sql.contains("customers")) {
            return plain;
        }
        return new FederationSqlRunner.Gated(plain.sql(), connection, "customers", null,
                Map.of("cust_id", "CUST_NO", "grade", "GRADE_CD"), Map.of("cust_id", "CUST", "grade", "CUST"),
                null, List.of(), false);
    }

    @Test
    @DisplayName("조합 결과의 컬럼이 적재 계보로 Code Mapping 이 등록된 물리 컬럼에 이어지면 라벨이 붙고 그 컬럼이 덮였다고 알린다")
    void theAssembledResultIsLabeledThroughTheLoadLineage() {
        registerGradeLabels();
        FederationSqlRunner.Prepared prepared = runner.prepare(LABELED_GOLD, VERSION).orElseThrow();

        FederationSqlRunner.Run run = runner.run(prepared, VERSION, USER, WF, "Gold", this::gateWithLineage, true);

        assertThat(table(run.result())).containsExactly(List.of("우수", 155L), List.of("일반", 70L));
        assertThat(run.mappedColumns()).containsExactly(0);
    }

    @Test
    @DisplayName("흘려 보내는 조합 결과도 sink 에 닿기 전에 batch 마다 라벨이 붙는다")
    void theStreamedAssemblyIsLabeledThroughTheLoadLineage() {
        registerGradeLabels();
        FederationSqlRunner.Prepared prepared = runner.prepare(LABELED_GOLD, VERSION).orElseThrow();
        List<Object[]> emitted = new ArrayList<>();

        FederationSqlRunner.Streamed streamed = runner.runStreaming(prepared, VERSION, USER, WF, "Gold",
                this::gateWithLineage, new SqlExecutor.RowBatchHandler() {
                    @Override
                    public void onHeader(List<ColumnHeader> columns) {
                    }

                    @Override
                    public void onBatch(List<Object[]> batch) {
                        emitted.addAll(batch);
                    }
                });

        assertThat(table(new SqlResult(streamed.columns(), emitted)))
                .containsExactly(List.of("우수", 155L), List.of("일반", 70L));
    }

    @Test
    @DisplayName("흘려 보낸 결과의 절별 분해는 조합 문장이 아니라 나누기 전 쓴 문장의 것이다 — 조각의 방언부터 대 본다")
    void theStreamedBreakdownIsTheAuthoredStatementsNotTheAssemblys() {
        AnalyzeSqlResult authored = AnalysisFixtures.analyzed().clauseBreakdown(Map.of("partial", true))
                .feature("has_cte", true).build();
        // 쓴 문장을 조각의 source 방언, 그다음 substrate 방언으로 읽을 때만 분해가 나온다 — 조합 문장이면 null 이다.
        when(gateway.authoredFirstPass(eq(LABELED_GOLD), eq(List.of("postgres", "oracle", "duckdb")), eq(VERSION),
                eq(USER))).thenReturn(authored);
        FederationSqlRunner.Prepared prepared = runner.prepare(LABELED_GOLD, VERSION).orElseThrow();

        FederationSqlRunner.Streamed streamed = runner.runStreaming(prepared, VERSION, USER, WF, "Gold",
                this::gateWithLineage, new SqlExecutor.RowBatchHandler() {
                    @Override
                    public void onHeader(List<ColumnHeader> columns) {
                    }

                    @Override
                    public void onBatch(List<Object[]> batch) {
                    }
                });

        assertThat(streamed.breakdown()).isEqualTo(authored.getClauseBreakdown());
    }

    @Test
    @DisplayName("쓴 문장의 절별 분해는 조각 추출과 나란히 돈다 — 행이 다 흐른 뒤에 줄 서지 않는다")
    void theAuthoredBreakdownRunsAlongsidePieceExtraction() {
        AnalyzeSqlResult authored = AnalysisFixtures.analyzed().clauseBreakdown(Map.of("partial", true))
                .feature("has_cte", true).build();
        CountDownLatch breakdownStarted = new CountDownLatch(1);
        extractionAwaits = breakdownStarted;
        when(gateway.authoredFirstPass(eq(LABELED_GOLD), any(), eq(VERSION), eq(USER))).thenAnswer(inv -> {
            breakdownStarted.countDown();
            return authored;
        });
        FederationSqlRunner.Prepared prepared = runner.prepare(LABELED_GOLD, VERSION).orElseThrow();

        FederationSqlRunner.Ran ran = runner.runInto(prepared, VERSION, USER, WF, "이 SQL", this::gateWithLineage,
                (lineage, assemblySql, fragmentSql) -> new SqlExecutor.RowBatchHandler() {
                    @Override
                    public void onHeader(List<ColumnHeader> columns) {
                    }

                    @Override
                    public void onBatch(List<Object[]> batch) {
                    }
                });

        // 분해가 추출 뒤에 돌면 추출은 끝내 풀리지 않은 채 지나간다.
        assertThat(releasedDuringExtraction).isNotEmpty().containsOnly(true);
        assertThat(ran.breakdown()).isEqualTo(authored.getClauseBreakdown());
    }

    @Test
    @DisplayName("호출자의 sink 로 흘린 결과도 나누기 전 쓴 문장의 절별 분해와 구조 신호를 돌려준다 — SQL agent 의 항목이 같은 분석을 싣는다")
    void theBreakdownOfARunIntoTheCallersSinkIsTheAuthoredStatements() {
        AnalyzeSqlResult authored = AnalysisFixtures.analyzed().clauseBreakdown(Map.of("partial", true))
                .feature("has_cte", true).build();
        when(gateway.authoredFirstPass(eq(LABELED_GOLD), eq(List.of("postgres", "oracle", "duckdb")), eq(VERSION),
                eq(USER))).thenReturn(authored);
        FederationSqlRunner.Prepared prepared = runner.prepare(LABELED_GOLD, VERSION).orElseThrow();

        FederationSqlRunner.Ran ran = runner.runInto(prepared, VERSION, USER, WF, "이 SQL", this::gateWithLineage,
                (lineage, assemblySql, fragmentSql) -> new SqlExecutor.RowBatchHandler() {
                    @Override
                    public void onHeader(List<ColumnHeader> columns) {
                    }

                    @Override
                    public void onBatch(List<Object[]> batch) {
                    }
                });

        assertThat(ran.breakdown()).isEqualTo(authored.getClauseBreakdown());
        // 조합 문장에는 조각으로 옮겨 간 CTE 가 없다 — 구조 신호도 쓴 문장의 것이어야 질의 유형이 복합이 된다.
        assertThat(ran.features()).containsEntry("has_cte", true);
    }

    @Test
    @DisplayName("한 source 로 끝나는 gold 는 나누지 않는다")
    void singleSourceGoldIsNotSplit() {
        assertThat(runner.prepare("SELECT * FROM (SELECT cust_id FROM orders) o", VERSION)).isEmpty();
        assertThat(runner.prepare("WITH o AS (SELECT cust_id FROM orders) SELECT * FROM o", VERSION)).isEmpty();
        // 조각 이름은 판정에 들지 않는다 — 적재 이름 꼴이어도 source 가 하나면 나누지 않는다.
        assertThat(runner.prepare("WITH federation_orders AS (SELECT cust_id FROM orders) SELECT * FROM federation_orders",
                VERSION)).isEmpty();
    }

    @Test
    @DisplayName("한 source 만 읽어도 조합 문장이 분포 함수를 부르면 나눠, 조각은 그 source 로 가고 함수는 DuckDB 에서 계산한다")
    void singleSourceStatementCallingADistributionFunctionIsSplit() {
        SqlResult result = runGold("""
                WITH o AS (SELECT cust_id, amt FROM orders)
                SELECT cust_id, ROUND(normal_cdf(0), 2) AS p FROM o GROUP BY cust_id ORDER BY cust_id
                """);

        assertThat(table(result)).containsExactly(List.of(1L, 0.5), List.of(2L, 0.5), List.of(3L, 0.5));
        assertThat(sentTo.get(pg.getId())).containsExactly("SELECT cust_id, amt FROM orders");
        assertThat(sentTo).doesNotContainKey(oracle.getId());
    }

    @Test
    @DisplayName("분포 함수 이름이 조각 안·문자열·주석·한정된 이름에만 있으면 한 source 문장은 나뉘지 않는다")
    void aDistributionFunctionNameOutsideTheAssemblyCallDoesNotSplit() {
        assertThat(runner.prepare("WITH o AS (SELECT normal_cdf(amt) AS p FROM orders) SELECT p FROM o", VERSION))
                .isEmpty();
        assertThat(runner.prepare("WITH o AS (SELECT amt FROM orders) SELECT 'normal_cdf(1)' AS s, amt FROM o"
                + " -- t_cdf(x)\n", VERSION)).isEmpty();
        assertThat(runner.prepare("WITH o AS (SELECT amt FROM orders) SELECT stats.normal_cdf(amt) FROM o", VERSION))
                .isEmpty();
    }

    @Test
    @DisplayName("WITH 도 서브쿼리도 없는 gold 는 model 이름을 조회하지도 않는다")
    void plainGoldSkipsTheTableLookup() {
        assertThat(runner.prepare("SELECT cust_id FROM orders", VERSION)).isEmpty();
        verify(sourceRouter, never()).reservedNames(any());
    }

    @Test
    @DisplayName("두 source 를 읽는데 나눌 서브쿼리가 없으면 나눌 수 없다고 거부한다")
    void spanningScopeWithoutSubqueriesIsRejected() {
        assertThatThrownBy(() -> runner.prepare(
                "SELECT * FROM (SELECT * FROM orders o JOIN customers c ON 1 = 1) j", VERSION))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("직접 읽");
    }
}
