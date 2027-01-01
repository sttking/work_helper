package com.daquv.quvi.service.federation.federationsql;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.fixture.BeanProviders;
import com.daquv.quvi.fixture.SqlAnalysisFixtures;
import com.daquv.quvi.fixture.ConnectionFixtures;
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
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.universe.UniverseService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — source 를 걸치는 문장을 나눠 돌린 답은 원본 DB 가 거부할 문장에 답하지 않는다. 값 하나를 쓰는 자리
 * (스칼라 서브쿼리)에서 다른 source 로 뺀 조각이 여러 행을 돌려주면 그중 한 행으로 답하지 않고 거절하고, 여러 행을 받는
 * 자리(IN·EXISTS·ANY·FROM 목록·괄호로 묶은 조인·집합 연산)의 조각은 행 수와 상관없이 그대로 답한다. 적재·조합은 실물 DuckDB substrate 다.
 *
 * Rule: FED-I13.1
 */
class FederationSqlScalarSubqueryRowsTest {

    private static final Long VERSION = 7L;
    private static final Set<String> SEMANTIC_TABLES = Set.of("orders", "price_list");
    private static final String ORDERS = "(SELECT id, price FROM orders) o";
    private static final String TWO_PRICES = "SELECT price FROM price_list WHERE item = 'X'";
    private static final String ONE_PRICE = "SELECT price FROM price_list WHERE item = 'Y'";

    private final DbSource pg = ConnectionFixtures.createPostgresConnection();
    private final DbSource oracle = ConnectionFixtures.createOracleConnection();
    private final SqlExecutor sqlExecutor = mock(SqlExecutor.class);
    private final SqlSourceRouter sourceRouter = mock(SqlSourceRouter.class);
    private final UniverseService universeService = mock(UniverseService.class);
    private FederationSubstrate substrate;
    private FederationSqlRunner runner;

    // price_list 의 'X' 는 두 행(100·200), 'Y' 는 한 행(300) — orders 는 그 세 가격을 하나씩 갖는다.
    private static final Map<String, SqlResult> ROWS = Map.of(
            "SELECT id, price FROM orders", result(List.of("id", "price"),
                    new Object[]{1L, 100L}, new Object[]{2L, 200L}, new Object[]{3L, 300L}),
            "SELECT price FROM orders", result(List.of("price"),
                    new Object[]{100L}, new Object[]{200L}, new Object[]{300L}),
            TWO_PRICES, result(List.of("price"), new Object[]{100L}, new Object[]{200L}),
            ONE_PRICE, result(List.of("price"), new Object[]{300L}));

    @BeforeEach
    void setUp() {
        substrate = new FederationSubstrate(new LoadLineageRegistry(), FederationSubstrate.Settings.builder().build());
        FederationQueryExecutor federation = new FederationQueryExecutor(sqlExecutor, substrate, SqlAnalysisFixtures.duckdbAnalyzers(), null, null, null,
                substrate.lineage(), BeanProviders.absent(), BeanProviders.absent());
        runner = new FederationSqlRunner(federation, substrate, sourceRouter, universeService,
                new ReverseCodeMappingApplier(new CodeMappingLoader(mock(CodeMappingService.class)),
                        mock(JoinAdjacencyIndexLoader.class)),
                mock(SemanticSqlGateway.class));

        when(sourceRouter.reservedNames(VERSION)).thenReturn(SEMANTIC_TABLES);
        when(sourceRouter.route(any(), any())).thenAnswer(inv -> routeOf(inv.getArgument(1)));
        when(universeService.dbConnectionForBinding(1L)).thenReturn(Optional.of(pg));
        when(universeService.dbConnectionForBinding(2L)).thenReturn(Optional.of(oracle));
        when(sqlExecutor.executeForFederationStreaming(any(ExecutableSql.class), any(DbSource.class),
                anyString(), anyString(), anyInt(), any(), any())).thenAnswer(inv -> {
            SqlResult produced = ROWS.get(inv.getArgument(0).toString());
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

    private static SqlResult result(List<String> names, Object[]... rows) {
        return new SqlResult(names.stream().map(n -> new ColumnHeader(n, ColumnType.BIGINT)).toList(), List.of(rows));
    }

    // orders 는 source 1, price_list 는 source 2.
    private static SqlSourceRouter.Route routeOf(Set<String> tables) {
        Set<Long> sources = new LinkedHashSet<>();
        tables.forEach(t -> sources.add(t.equalsIgnoreCase("orders") ? 1L : 2L));
        if (sources.size() != 1) {
            return new SqlSourceRouter.Route(null, List.copyOf(tables), "소스가 갈렸습니다.");
        }
        return new SqlSourceRouter.Route(sources.iterator().next(), List.copyOf(tables), null);
    }

    private List<List<Object>> run(String sql) {
        FederationSqlRunner.Prepared prepared = runner.prepare(sql, VERSION).orElseThrow();
        SqlResult result = runner.run(prepared, VERSION, "u-1", "wf-1", "Gold",
                (piece, on) -> FederationSqlRunner.Gated.physical(ExecutableSqlFixtures.executable(piece).sql(), on),
                false).result();
        List<List<Object>> out = new ArrayList<>();
        for (Object[] row : result.rows()) {
            out.add(List.of(row));
        }
        return out;
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "SELECT o.id FROM " + ORDERS + " WHERE o.price = (" + TWO_PRICES + ")",
            "SELECT (" + TWO_PRICES + ") AS p, o.id FROM " + ORDERS,
            "SELECT o.id, (" + TWO_PRICES + ") AS p FROM " + ORDERS,
            "SELECT o.id FROM " + ORDERS + " WHERE o.price > COALESCE((" + TWO_PRICES + "), 0)",
            "SELECT o.id FROM " + ORDERS + " WHERE o.price = ((" + TWO_PRICES + "))",
            "SELECT o.id FROM " + ORDERS + " WHERE o.price IS DISTINCT FROM ((" + TWO_PRICES + "))",
            "SELECT o.id FROM " + ORDERS + " WHERE o.price IS DISTINCT FROM (" + TWO_PRICES + ")",
            "SELECT o.id FROM " + ORDERS + " WHERE EXTRACT(YEAR FROM (" + TWO_PRICES + ")) = 2026",
            "SELECT o.id FROM " + ORDERS + " JOIN (SELECT 1 AS one) k ON ((" + TWO_PRICES + ") = o.price)",
    })
    @DisplayName("값 하나를 쓰는 자리의 조각이 두 행을 돌려주면 첫 행으로 답하지 않고 그 조각과 행 수를 말하며 거절한다")
    void aScalarPieceWithSeveralRowsIsRefused(String sql) {
        assertThatThrownBy(() -> run(sql)).isInstanceOfSatisfying(BusinessException.class, e -> {
            assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.SQL_EXECUTION_FAILED);
            assertThat(e.getMessage()).contains("Gold 에서 price_list 을(를) 읽는 조각", "2행", "IN");
        });
    }

    @Test
    @DisplayName("값 하나를 쓰는 자리의 조각이 한 행이면 그 값으로 답한다")
    void aScalarPieceWithOneRowAnswers() {
        assertThat(run("SELECT o.id FROM " + ORDERS + " WHERE o.price = (" + ONE_PRICE + ")"))
                .containsExactly(List.of(3L));
    }

    @Test
    @DisplayName("IS DISTINCT FROM 바로 뒤의 조각은 FROM 절의 표가 아니라 값으로 읽는다")
    void aPieceRightAfterIsDistinctFromIsAValue() {
        assertThat(run("SELECT o.id FROM " + ORDERS + " WHERE o.price IS DISTINCT FROM (" + ONE_PRICE
                + ") ORDER BY o.id")).containsExactly(List.of(1L), List.of(2L));
    }

    @Test
    @DisplayName("EXTRACT(… FROM …) 안의 조각은 FROM 절의 표가 아니라 값으로 읽는다")
    void aPieceInsideExtractIsAValue() {
        StatementSplitter.Plan plan = StatementSplitter.split("SELECT EXTRACT(YEAR FROM (" + ONE_PRICE + ")) AS y",
                SEMANTIC_TABLES).orElseThrow();
        assertThat(plan.assemblySql()).isEqualTo("SELECT EXTRACT(YEAR FROM (SELECT * FROM piece_1)) AS y");
        assertThat(plan.fragments()).allMatch(StatementSplitter.Fragment::scalar);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "SELECT o.id FROM " + ORDERS + " WHERE o.price IN (" + TWO_PRICES + ") ORDER BY o.id",
            "SELECT o.id FROM " + ORDERS + " WHERE NOT (o.price NOT IN (" + TWO_PRICES + ")) ORDER BY o.id",
            "SELECT o.id FROM " + ORDERS + " WHERE o.price = ANY (" + TWO_PRICES + ") ORDER BY o.id",
            "SELECT o.id FROM " + ORDERS + " WHERE EXISTS (" + TWO_PRICES + ") AND o.id < 3 ORDER BY o.id",
            "SELECT o.id FROM " + ORDERS + ", (" + TWO_PRICES + ") p WHERE o.price = p.price ORDER BY o.id",
            "SELECT o.id FROM " + ORDERS + " JOIN (" + TWO_PRICES + ") p ON o.price = p.price ORDER BY o.id",
    })
    @DisplayName("여러 행을 받는 자리(IN·NOT IN·ANY·EXISTS·FROM 목록·JOIN)의 조각은 두 행이어도 그대로 답한다")
    void aPieceWhosePositionTakesManyRowsAnswers(String sql) {
        assertThat(run(sql)).containsExactly(List.of(1L), List.of(2L));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "SELECT o.id FROM ((" + TWO_PRICES + ") p JOIN " + ORDERS + " ON o.price = p.price) ORDER BY o.id",
            "SELECT o.id FROM (SELECT 1 AS one) k JOIN ((" + TWO_PRICES + ") p JOIN " + ORDERS
                    + " ON o.price = p.price) ON k.one = 1 ORDER BY o.id",
            "SELECT o.id FROM (SELECT 1 AS one) k, ((" + TWO_PRICES + ") p JOIN " + ORDERS
                    + " ON o.price = p.price) ORDER BY o.id",
    })
    @DisplayName("FROM·JOIN 뒤나 FROM 목록에서 괄호로 묶은 조인의 첫 조각은 두 행이어도 그대로 답한다")
    void theFirstPieceOfAParenthesizedJoinAnswers(String sql) {
        assertThat(run(sql)).containsExactly(List.of(1L), List.of(2L));
    }

    // 분석기가 겹쳐 묶은 조인을 읽지 못해 조합까지 돌릴 수 없다 — 나누는 단계의 판정만 본다.
    @Test
    @DisplayName("겹쳐 묶은 조인의 첫 조각도 값 하나를 쓰는 자리로 보지 않는다")
    void theFirstPieceOfANestedParenthesizedJoinTakesManyRows() {
        StatementSplitter.Plan plan = StatementSplitter.split("SELECT o.id FROM (((" + TWO_PRICES + ") p JOIN "
                + ORDERS + " ON o.price = p.price) JOIN (SELECT 1 AS one) k ON k.one = 1)", SEMANTIC_TABLES,
                tables -> tables.size() == 1).orElseThrow();
        assertThat(plan.fragments()).hasSize(2).noneMatch(StatementSplitter.Fragment::scalar);
    }

    @Test
    @DisplayName("집합 연산의 피연산자인 조각은 두 행이어도 그대로 답한다")
    void aSetOperandPieceAnswers() {
        assertThat(run("SELECT u.price FROM ((SELECT price FROM orders) UNION ALL (" + TWO_PRICES + ")) u"
                + " ORDER BY u.price"))
                .containsExactly(List.of(100L), List.of(100L), List.of(200L), List.of(200L), List.of(300L));
    }

    @Test
    @DisplayName("서브쿼리 안 CTE 의 본문인 조각은 두 행이어도 그대로 답한다")
    void aCteBodyPieceInsideASubqueryAnswers() {
        assertThat(run(cteBodyInsideASubquery(""))).containsExactly(List.of(1L), List.of(2L));
    }

    // 읽기 전용 판정의 분석기가 AS MATERIALIZED 를 읽지 못한다 — 판정하지 못한 조합 문장은 돌리지 않는다(#8889).
    @Test
    @DisplayName("읽기 전용 판정이 읽지 못하는 조합 문장(AS MATERIALIZED)은 돌리지 않고 이유를 말하며 거절한다")
    void anAssemblyTheJudgmentCannotParseIsRefused() {
        assertThatThrownBy(() -> run(cteBodyInsideASubquery("MATERIALIZED ")))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.INVALID_INPUT))
                .hasMessageContaining("MATERIALIZED");
    }

    private static String cteBodyInsideASubquery(String materialized) {
        return "SELECT x.id FROM (WITH p AS " + materialized + "(" + TWO_PRICES + "),"
                + " o AS (SELECT id, price FROM orders) SELECT o.id FROM o JOIN p ON o.price = p.price) x"
                + " ORDER BY x.id";
    }
}
