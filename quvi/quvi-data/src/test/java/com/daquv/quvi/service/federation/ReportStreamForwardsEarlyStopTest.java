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
 * Purpose: invariant — 한 소스로 끝나는 문장도 받는 쪽의 "더 받지 않음"·꼬리 행 요청이 원천까지 닿고, 건너뛴 뒤의
 * 꼬리 행에도 본문 행과 같은 라벨이 달린다. 소스가 갈린 문장과 갈리지 않은 문장이 다르게 굴지 않는다.
 */
class ReportStreamForwardsEarlyStopTest {

    private static final String SQL = "SELECT a.STAT_CD AS 상태 FROM ACCT a";
    private static final Long VERSION = 7L;

    @Test
    @DisplayName("단일 소스 문장은 sink 의 wantsMore·tailRows 를 원천에 전하고, 건너뛴 꼬리 행에도 라벨을 단다")
    void forwardsEarlyStopAndLabelsTail() throws Exception {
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

        // 원천 역할 — 첫 batch 뒤에 받는 쪽이 더 안 받겠다면 남은 것을 건너뛰고 꼬리 행만 넘긴다.
        List<Object> seenAtSource = new ArrayList<>();
        SqlExecutor sqlExecutor = mock(SqlExecutor.class);
        doAnswer(inv -> {
            SqlExecutor.RowBatchHandler handler = inv.getArgument(5);
            handler.onHeader(List.of(new ColumnHeader("상태", ColumnType.VARCHAR)));
            List<Object[]> batch = new ArrayList<>();
            batch.add(new Object[]{"01"});
            handler.onBatch(batch);
            seenAtSource.add(handler.wantsMore());
            seenAtSource.add(handler.tailRows());
            List<Object[]> tail = new ArrayList<>();
            tail.add(new Object[]{"01"});
            handler.onRestSkipped(100L, tail);
            return null;
        }).when(sqlExecutor).executeStreaming(any(), any(), anyString(), anyString(), anyInt(), any(), any());
        FederationQueryExecutor executor = new FederationQueryExecutor(
                sqlExecutor, mock(FederationSubstrate.class), null, null, gateway, reverse,
                new LoadLineageRegistry(), BeanProviders.absent(), BeanProviders.absent());

        List<Object> skipped = new ArrayList<>();
        long[] total = {-1};
        SqlExecutor.RowBatchHandler sink = new SqlExecutor.RowBatchHandler() {
            @Override
            public void onHeader(List<ColumnHeader> columns) {
            }

            @Override
            public void onBatch(List<Object[]> rows) {
            }

            @Override
            public boolean wantsMore() {
                return false;
            }

            @Override
            public int tailRows() {
                return 1;
            }

            @Override
            public void onRestSkipped(long totalRows, List<Object[]> lastRows) {
                total[0] = totalRows;
                lastRows.forEach(row -> skipped.add(row[0]));
            }
        };

        executor.executeShapedStreaming(SQL, ConnectionFixtures.createOracleConnection(), "wf-1", "user-1", 1000, sink);

        assertThat(seenAtSource).containsExactly(false, 1);
        assertThat(total[0]).isEqualTo(100L);
        assertThat(skipped).containsExactly("정상");
    }
}
