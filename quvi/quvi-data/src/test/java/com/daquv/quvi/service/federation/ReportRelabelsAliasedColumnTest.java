package com.daquv.quvi.service.federation;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.fixture.BeanProviders;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.service.sl.codemapping.CodeMappingLoader;
import com.daquv.quvi.service.sl.codemapping.CodeMappingService;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier;
import com.daquv.quvi.service.sl.retrieval.JoinAdjacencyIndexLoader;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.analyze.SqlAnalyzer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 소스가 갈리지 않은 보고서도 별칭을 붙여 고른 코드 컬럼에 라벨을 단다. 같은 보고서가 문장이
 * 갈렸는지에 따라 라벨이나 코드로 보이지 않는다.
 *
 * <p>되짚기는 실제 분석기로 읽는다 — 손으로 넣은 되짚기로는 분석기 → 관문 → 라벨링의 계약이 잠기지 않는다.
 *
 * Rule: CM-A6
 */
class ReportRelabelsAliasedColumnTest {

    private static final String SQL = "SELECT a.STAT_CD AS 상태 FROM ACCT a";
    private static final Long VERSION = 7L;

    @Test
    @DisplayName("단일 소스 보고서는 별칭을 붙인 코드 컬럼에도 라벨을 단다")
    void aliasedCodeColumnIsLabeled() throws Exception {
        CodeMappingService codeMappingService = mock(CodeMappingService.class);
        Map<String, Map<String, String>> reverseMap = new LinkedHashMap<>();
        reverseMap.put("STAT_CD", new LinkedHashMap<>(Map.of("01", "정상")));
        when(codeMappingService.loadReversedCodeMappingsByVersion(VERSION)).thenReturn(reverseMap);
        ReverseCodeMappingApplier reverse = new ReverseCodeMappingApplier(
                new CodeMappingLoader(codeMappingService), mock(JoinAdjacencyIndexLoader.class));

        SqlAnalyzer.Analysis analysis = SqlAnalyzer.analyze(SQL, "postgres", null, false);
        SemanticSqlGateway gateway = mock(SemanticSqlGateway.class);
        when(gateway.resolveVersionId(any())).thenReturn(VERSION);
        when(gateway.rewrite(any())).thenReturn(new SemanticSqlGateway.Rewritten(SQL, null, List.of(),
                List.of(), analysis.selectAliasTrace(), analysis.selectSourceTables(), Set.of("ACCT"),
                null, null, null));
        when(gateway.toExecutable(any(), any())).thenReturn(ExecutableSqlFixtures.executable(SQL));

        SqlExecutor sqlExecutor = mock(SqlExecutor.class);
        doAnswer(inv -> {
            SqlExecutor.RowBatchHandler handler = inv.getArgument(5);
            handler.onHeader(List.of(new ColumnHeader("상태", ColumnType.VARCHAR)));
            List<Object[]> batch = new ArrayList<>();
            batch.add(new Object[]{"01"});
            handler.onBatch(batch);
            return null;
        }).when(sqlExecutor).executeStreaming(any(), any(), anyString(), anyString(), anyInt(), any(), any());
        FederationQueryExecutor executor = new FederationQueryExecutor(
                sqlExecutor, mock(FederationSubstrate.class), null, null, gateway, reverse,
                new LoadLineageRegistry(), BeanProviders.absent(), BeanProviders.absent());

        List<Object> cells = new ArrayList<>();
        SqlExecutor.RowBatchHandler sink = new SqlExecutor.RowBatchHandler() {
            @Override
            public void onHeader(List<ColumnHeader> columns) {
            }

            @Override
            public void onBatch(List<Object[]> rows) {
                rows.forEach(row -> cells.add(row[0]));
            }
        };

        executor.executeShapedStreaming(SQL, ConnectionFixtures.createOracleConnection(), "wf-1", "user-1", 1000, sink);

        assertThat(cells).containsExactly("정상");
    }
}
