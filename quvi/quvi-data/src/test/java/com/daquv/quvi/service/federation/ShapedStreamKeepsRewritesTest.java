package com.daquv.quvi.service.federation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.dto.query.ExecutionRewrite;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.fixture.BeanProviders;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.access.AccessShaper;

/**
 * Rule: SX-C4 — the shared execution path of stored statements (reports, data endpoints, notification conditions)
 * returns the transformations the statement went through as one list, not only the Access Rules that applied.
 */
class ShapedStreamKeepsRewritesTest {

    private static final String SQL = "SELECT cust_id FROM orders";

    @Test
    void aSingleStatementRunReturnsEveryTransformationItWentThrough() {
        DbSource connection = ConnectionFixtures.createPostgresConnection();
        List<ExecutionRewrite> went = List.of(ExecutionRewrite.sl("orders", "ORDERS_T", null),
                new ExecutionRewrite(ExecutionRewrite.Kind.CODE, "정상", "01", "STAT_CD"),
                ExecutionRewrite.accessRule("region = 'KR'", "orders"));
        SemanticSqlGateway gateway = mock(SemanticSqlGateway.class);
        when(gateway.rewrite(any())).thenReturn(ExecutableSqlFixtures.rewritten(SQL));
        SemanticSqlGateway.Executable plain = ExecutableSqlFixtures.executable(SQL, true,
                List.of(new AccessShaper.AppliedRule("orders", "WHERE", "region = 'KR'", "orders", null)));
        when(gateway.toExecutable(any(), any())).thenReturn(new SemanticSqlGateway.Executable(plain.sql(), null,
                false, null, List.of(), false, true, went, plain.accessRules(), List.of(), plain.distortionContexts(),
                SQL, List.of()));
        FederationQueryExecutor executor = new FederationQueryExecutor(mock(SqlExecutor.class),
                mock(FederationSubstrate.class), null, null, gateway, null, new LoadLineageRegistry(),
                BeanProviders.absent(), BeanProviders.absent());

        FederationQueryExecutor.ShapedStream stream = executor.executeShapedStreaming(SQL, connection, "wf", "u-1",
                FederationQueryExecutor.REPORT_STREAM_BATCH, mock(SqlExecutor.RowBatchHandler.class));

        assertThat(stream.rewrites()).containsExactlyElementsOf(went);
    }
}
