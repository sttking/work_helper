package com.daquv.quvi.service.federation.federationsql;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.fixture.BeanProviders;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.fixture.SqlAnalysisFixtures;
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
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.util.AsyncExecutorSwap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.springframework.core.task.TaskRejectedException;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — a Federation SQL whose breakdown the full shared pool refuses to take still returns its rows;
 * only the breakdown is missing.
 *
 * Rule: QB-I3
 */
// 공용 executor 를 바꿔 끼운다 — JVM 에 하나뿐인 static 이라 혼자 돈다.
@Isolated
class RefusedBreakdownStartKeepsTheRowsTest {

    private static final Long VERSION = 7L;

    private final FederationSubstrate substrate = new FederationSubstrate(new LoadLineageRegistry(),
            FederationSubstrate.Settings.builder().sliceMaxRows(100).build());

    @AfterEach
    void tearDown() {
        substrate.shutdown();
    }

    @Test
    void theRowsArriveWithoutABreakdownWhenTheSharedPoolRefusesIt() {
        FederationSqlRunner runner = runner();
        FederationSqlRunner.Prepared prepared = runner.prepare("""
                WITH o AS (SELECT cust_id FROM orders),
                     c AS (SELECT cust_id FROM customers)
                SELECT o.cust_id FROM o JOIN c ON o.cust_id = c.cust_id
                """, VERSION).orElseThrow();
        List<Object[]> rows = new ArrayList<>();

        FederationSqlRunner.Ran ran;
        try (AsyncExecutorSwap full = AsyncExecutorSwap.use(task -> {
            throw new TaskRejectedException("pool is full");
        })) {
            ran = runner.runInto(prepared, VERSION, "user1", "wf-1", "SQL",
                    (sql, start) -> FederationSqlRunner.Gated.physical(ExecutableSqlFixtures.of(sql), start),
                    (lineage, assemblySql, fragmentSql) -> new SqlExecutor.RowBatchHandler() {
                        @Override
                        public void onHeader(List<ColumnHeader> columns) {
                        }

                        @Override
                        public void onBatch(List<Object[]> batch) {
                            rows.addAll(batch);
                        }
                    });
        }

        assertThat(rows).containsExactly(new Object[]{1L});
        assertThat(ran.breakdown()).isNull();
    }

    private FederationSqlRunner runner() {
        DbSource pg = ConnectionFixtures.createPostgresConnection();
        DbSource oracle = ConnectionFixtures.createOracleConnection();
        SqlSourceRouter sourceRouter = mock(SqlSourceRouter.class);
        when(sourceRouter.reservedNames(VERSION)).thenReturn(Set.of("orders", "customers"));
        when(sourceRouter.route(any(), any())).thenAnswer(inv -> {
            Set<String> semanticTables = inv.getArgument(1);
            return semanticTables.size() > 1
                    ? new SqlSourceRouter.Route(null, List.copyOf(semanticTables), "several sources")
                    : new SqlSourceRouter.Route(semanticTables.contains("orders") ? 1L : 2L,
                            List.copyOf(semanticTables), null);
        });
        UniverseService universeService = mock(UniverseService.class);
        when(universeService.dbConnectionForBinding(1L)).thenReturn(Optional.of(pg));
        when(universeService.dbConnectionForBinding(2L)).thenReturn(Optional.of(oracle));
        SqlExecutor sqlExecutor = mock(SqlExecutor.class);
        when(sqlExecutor.executeForFederationStreaming(any(ExecutableSql.class), any(DbSource.class),
                anyString(), anyString(), anyInt(), any(), any())).thenAnswer(inv -> {
            FederationSliceSink sink = inv.getArgument(5);
            sink.open(List.of(new ColumnHeader("cust_id", ColumnType.BIGINT)));
            sink.accept(List.<Object[]>of(new Object[]{1L}));
            return 1L;
        });
        FederationQueryExecutor federation = new FederationQueryExecutor(
                sqlExecutor, substrate, SqlAnalysisFixtures.duckdbAnalyzers(), null, null, null,
                substrate.lineage(), BeanProviders.absent(), BeanProviders.absent());
        return new FederationSqlRunner(federation, substrate, sourceRouter, universeService,
                mock(ReverseCodeMappingApplier.class), mock(SemanticSqlGateway.class));
    }
}
