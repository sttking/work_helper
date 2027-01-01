package com.daquv.quvi.service.federation.federationsql;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.fixture.BeanProviders;
import com.daquv.quvi.fixture.SqlAnalysisFixtures;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.service.federation.FederationQueryExecutor;
import com.daquv.quvi.service.federation.FederationSliceSink;
import com.daquv.quvi.service.federation.FederationSubstrate;
import com.daquv.quvi.service.federation.LoadLineageRegistry;
import com.daquv.quvi.service.sl.SqlSourceRouter;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier;
import com.daquv.quvi.service.sql.ExecutableSql;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService.AppliedRewrite;
import com.daquv.quvi.service.universe.UniverseService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

/**
 * Purpose: invariant — a piece of a split statement that reads several semantic tables of one source records, per
 * loaded column, the semantic table that column's real table came from, as an extraction the agent runs does.
 *
 * Rule: FED-I7.1
 */
class FederationSqlLineageTest {

    private static final String USER = "u-1";
    private static final String WF = "wf-gold";
    private static final Long VERSION = 7L;

    // accounts·products 는 source 1, customers 는 source 2.
    private static final Set<String> SEMANTIC_TABLES = Set.of("accounts", "products", "customers");

    private final DbSource pg = ConnectionFixtures.createPostgresConnection();
    private final DbSource oracle = ConnectionFixtures.createOracleConnection();

    /** 적재명 → 그 적재에 기록된 계보 — 문장이 끝나면 적재와 함께 걷히므로 기록되는 순간 잡아 둔다. */
    private final Map<String, Map<String, LoadLineageRegistry.ColumnOrigin>> recorded = new ConcurrentHashMap<>();

    private final FederationSubstrate substrate = new FederationSubstrate(new LoadLineageRegistry() {
        @Override
        public void record(String workflowId, String loadName, Map<String, ColumnOrigin> byColumn) {
            recorded.put(loadName.toLowerCase(Locale.ROOT), Map.copyOf(byColumn));
            super.record(workflowId, loadName, byColumn);
        }
    }, FederationSubstrate.Settings.builder().sliceMaxRows(100_000).build());
    private final SqlExecutor sqlExecutor = mock(SqlExecutor.class);
    private final SqlSourceRouter sourceRouter = mock(SqlSourceRouter.class);
    private final UniverseService universeService = mock(UniverseService.class);

    private FederationSqlRunner runner;

    @BeforeEach
    void setUp() {
        FederationQueryExecutor federation = new FederationQueryExecutor(
                sqlExecutor, substrate, SqlAnalysisFixtures.duckdbAnalyzers(), null, null, null,
                substrate.lineage(), BeanProviders.absent(), BeanProviders.absent());
        runner = new FederationSqlRunner(federation, substrate, sourceRouter, universeService,
                mock(ReverseCodeMappingApplier.class), mock(SemanticSqlGateway.class));

        lenient().when(sourceRouter.reservedNames(VERSION)).thenReturn(SEMANTIC_TABLES);
        lenient().when(sourceRouter.route(any(), any())).thenAnswer(inv -> routeOf(inv.getArgument(1)));
        lenient().when(universeService.dbConnectionForBinding(1L)).thenReturn(Optional.of(pg));
        lenient().when(universeService.dbConnectionForBinding(2L)).thenReturn(Optional.of(oracle));
        lenient().when(sqlExecutor.executeForFederationStreaming(any(ExecutableSql.class), any(DbSource.class),
                anyString(), anyString(), anyInt(), any(), any())).thenAnswer(inv -> {
            SqlResult produced = inv.getArgument(1) == pg ? accountRows() : customerRows();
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

    @Test
    void eachColumnOfAPieceReadingTwoSemanticTablesKeepsItsOwnSemanticTable() {
        String gold = """
                WITH ap AS (SELECT a.cust_id, a.bal, p.nm FROM accounts a JOIN products p ON a.prd_id = p.prd_id),
                     c AS (SELECT cust_id, grade FROM customers)
                SELECT c.grade, ap.nm, ap.bal FROM ap JOIN c ON ap.cust_id = c.cust_id
                """;
        FederationSqlRunner.Prepared prepared = runner.prepare(gold, VERSION).orElseThrow();

        runner.run(prepared, VERSION, USER, WF, "Gold", this::gate, false);

        assertThat(recorded.get("ap")).hasEntrySatisfying("bal", o -> assertThat(o.semanticTableName()).isEqualTo("accounts"))
                .hasEntrySatisfying("cust_id", o -> assertThat(o.semanticTableName()).isEqualTo("accounts"))
                .hasEntrySatisfying("nm", o -> assertThat(o.semanticTableName()).isEqualTo("products"));
        assertThat(recorded.get("c")).hasEntrySatisfying("grade",
                o -> assertThat(o.semanticTableName()).isEqualTo("customers"));
    }

    // Semantic Layer 관문이 하는 일 중 계보 재료만 흉내 낸다 — semantic table 이름을 실테이블로 치환한 기록과 컬럼의 출처.
    private FederationSqlRunner.Gated gate(String sql, DbSource connection) {
        if (sql.contains("customers")) {
            return new FederationSqlRunner.Gated(ExecutableSqlFixtures.of(sql), connection, "customers", null,
                    Map.of("cust_id", "CUST_NO", "grade", "GRADE"), Map.of("cust_id", "CUST", "grade", "CUST"),
                    null, List.of(), false);
        }
        return new FederationSqlRunner.Gated(ExecutableSqlFixtures.of(sql), connection, "accounts",
                LoadLineageRegistry.semanticTableByTable(List.of(new AppliedRewrite("TABLE", "accounts", "public.ACCT", null),
                        new AppliedRewrite("TABLE", "products", "PRD", null)),
                        new SqlSourceRouter.Route(1L, List.of("accounts", "products"), null)),
                Map.of("cust_id", "CUST_NO", "bal", "BAL", "nm", "NM"),
                Map.of("cust_id", "public.ACCT", "bal", "public.ACCT", "nm", "PRD"),
                null, List.of(), false);
    }

    private static SqlResult accountRows() {
        return new SqlResult(
                List.of(new ColumnHeader("cust_id", ColumnType.BIGINT), new ColumnHeader("bal", ColumnType.BIGINT),
                        new ColumnHeader("nm", ColumnType.VARCHAR)),
                List.<Object[]>of(new Object[]{1L, 100L, "basic"}, new Object[]{2L, 70L, "plus"}));
    }

    private static SqlResult customerRows() {
        return new SqlResult(
                List.of(new ColumnHeader("cust_id", ColumnType.BIGINT), new ColumnHeader("grade", ColumnType.VARCHAR)),
                List.<Object[]>of(new Object[]{1L, "gold"}, new Object[]{2L, "silver"}));
    }

    private static SqlSourceRouter.Route routeOf(Set<String> semanticTables) {
        Set<Long> sources = new LinkedHashSet<>();
        for (String m : semanticTables) {
            sources.add(m.equalsIgnoreCase("customers") ? 2L : 1L);
        }
        if (sources.isEmpty()) {
            return new SqlSourceRouter.Route(null, List.of(), null);
        }
        if (sources.size() > 1) {
            return new SqlSourceRouter.Route(null, List.copyOf(semanticTables), "소스가 갈렸습니다.");
        }
        return new SqlSourceRouter.Route(sources.iterator().next(), List.copyOf(semanticTables), null);
    }
}
