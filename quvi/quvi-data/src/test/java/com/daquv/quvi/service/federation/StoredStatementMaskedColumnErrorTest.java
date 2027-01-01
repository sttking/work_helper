package com.daquv.quvi.service.federation;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.MaskFormat;
import com.daquv.quvi.exception.StatementRefusedException;
import com.daquv.quvi.fixture.BeanProviders;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.service.sl.SqlSourceRouter;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.StatementTargetResolver;
import com.daquv.quvi.service.sql.access.AccessShaper;
import com.daquv.quvi.service.sql.analyze.SelectAliasTrace;
import com.daquv.quvi.service.sql.mask.SensitiveMasker;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — a Data Endpoint, report or notification condition statement that names a column masked for
 * ordinary users does not hand out the original value through the DB's error: a conversion error goes out with its codes
 * only, even when the column is hidden from users alone, since the runner is not always the one who reads the answer. An
 * error that only repeats the statement, and an error of a statement naming no such column, keep the DB's text.
 *
 * Rule: DM-O1
 */
class StoredStatementMaskedColumnErrorTest {

    private static final String ORIGINAL = "ORIGINAL-VALUE";
    private static final String CAST_MASKED = "SELECT CAST(ssn AS INTEGER) FROM customer";
    private static final SQLException CONVERSION = new SQLException(
            "ERROR: invalid input syntax for type integer: \"" + ORIGINAL + "\"", "22P02");
    private static final SQLException SYNTAX = new SQLException("ERROR: syntax error at or near \"FORM\"", "42601");
    private static final DbSource CONNECTION = ConnectionFixtures.createPostgresConnection();

    @Test
    void aConversionErrorOfAMaskedColumnGoesOutWithItsCodesOnly() {
        Throwable thrown = run(CAST_MASKED, CONVERSION);

        assertThat(thrown).isInstanceOf(StatementRefusedException.class);
        assertThat(thrown.getMessage()).doesNotContain(ORIGINAL).contains("22P02", "Masking");
    }

    @Test
    void aSyntaxErrorKeepsTheDbText() {
        assertThat(run("SELECT ssn FORM customer", SYNTAX)).hasMessageContaining(SYNTAX.getMessage());
    }

    @Test
    void aStatementNamingNoMaskedColumnKeepsTheDbText() {
        assertThat(run("SELECT CAST(region AS INTEGER) FROM customer", CONVERSION))
                .hasMessageContaining(CONVERSION.getMessage());
    }

    private static Throwable run(String sql, SQLException error) {
        AccessShaper shaper = mock(AccessShaper.class);
        when(shaper.userCatalog()).thenReturn(new SensitiveMasker.Catalog(Map.of("ssn", MaskFormat.FULL),
                Set.of("ssn", "region")));
        SemanticSqlGateway gateway = mock(SemanticSqlGateway.class);
        when(gateway.rewrite(any())).thenReturn(new SemanticSqlGateway.Rewritten(sql, null, List.of(), List.of(),
                Map.of(), Map.of(), Map.of(), Set.of(), null, new SqlSourceRouter.Route(null, List.of(), null),
                new StatementTargetResolver.Target(CONNECTION, shaper, null, null),
                SelectAliasTrace.Concatenations.NONE, Map.of(), Map.of()));
        SemanticSqlGateway.Executable executable = ExecutableSqlFixtures.executable(sql, false, List.of());
        when(gateway.toExecutable(any(), any())).thenReturn(executable);
        SqlExecutor executor = mock(SqlExecutor.class);
        when(executor.executeStreaming(any(), any(), anyString(), anyString(), anyInt(), any(), any()))
                .thenThrow(new StatementRefusedException("Query Execution Failed: " + error.getMessage(), error));
        FederationQueryExecutor federation = new FederationQueryExecutor(executor, mock(FederationSubstrate.class),
                null, null, gateway, null, new LoadLineageRegistry(), BeanProviders.absent(), BeanProviders.absent());
        return catchThrowable(() -> federation.executeShapedStreaming(sql, CONNECTION, "wf", "user1",
                FederationQueryExecutor.REPORT_STREAM_BATCH, NO_ROWS));
    }

    private static final SqlExecutor.RowBatchHandler NO_ROWS = new SqlExecutor.RowBatchHandler() {
        @Override
        public void onHeader(List<ColumnHeader> columns) {
        }

        @Override
        public void onBatch(List<Object[]> batch) {
        }
    };
}
