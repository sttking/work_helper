package com.daquv.quvi.service.federation;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.fixture.BeanProviders;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlRequest;
import com.daquv.quvi.service.sql.SqlExecutor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 리포트 실행에서 문장을 푸는 정방향 치환과 결과를 라벨로 되돌리는 역방향 라벨링은
 *          같은 Semantic Layer version 의 Code Mapping 을 본다.
 *
 * Rule: CM-I3
 */
class ReportRelabelVersionTest {

    private static final String SQL = "SELECT product_name FROM products";
    private static final Long RESOLVED_VERSION = 9L;

    @Test
    @DisplayName("리포트 라벨링은 문장을 풀 때 정해진 version 을 쓴다 — 결과가 올 때 다시 풀지 않는다")
    void relabelingUsesTheVersionTheStatementWasShapedUnder() throws Exception {
        DbSource connection = ConnectionFixtures.createOracleConnection();
        SqlExecutor sqlExecutor = mock(SqlExecutor.class);
        SemanticSqlGateway gateway = mock(SemanticSqlGateway.class);
        ReverseCodeMappingApplier reverse = mock(ReverseCodeMappingApplier.class);
        when(gateway.resolveVersionId(any())).thenReturn(RESOLVED_VERSION);
        when(gateway.rewrite(any())).thenReturn(ExecutableSqlFixtures.rewritten(SQL));
        when(gateway.toExecutable(any(), any())).thenReturn(ExecutableSqlFixtures.executable(SQL));
        doAnswer(inv -> {
            SqlExecutor.RowBatchHandler handler = inv.getArgument(5);
            handler.onHeader(List.of(new ColumnHeader("product_name", ColumnType.VARCHAR)));
            handler.onBatch(List.<Object[]>of(new Object[]{"A"}));
            return null;
        }).when(sqlExecutor).executeStreaming(any(), any(), anyString(), anyString(), anyInt(), any(), any());
        FederationQueryExecutor executor = new FederationQueryExecutor(
                sqlExecutor, mock(FederationSubstrate.class), null, null, gateway, reverse,
                new LoadLineageRegistry(), BeanProviders.absent(), BeanProviders.absent());

        executor.executeShapedStreaming(SQL, connection, "wf-1", "user-1", 1000, mock(SqlExecutor.RowBatchHandler.class));

        ArgumentCaptor<SemanticSqlRequest> forward = ArgumentCaptor.forClass(SemanticSqlRequest.class);
        verify(gateway).rewrite(forward.capture());
        assertThat(forward.getValue().versionId()).isEqualTo(RESOLVED_VERSION);
        verify(reverse).newBatchMapper(eq("user-1"), eq(RESOLVED_VERSION), any());
    }
}
