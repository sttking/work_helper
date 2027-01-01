package com.daquv.quvi.service.report;

import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.service.federation.FederationQueryExecutor;
import com.daquv.quvi.service.federation.FederationQueryExecutor.ShapedExecution;
import com.daquv.quvi.service.federation.FederationQueryExecutor.ShapedStream;
import com.daquv.quvi.service.sql.SqlExecutor;

import org.mockito.stubbing.Answer;

import java.util.ArrayList;
import java.util.List;

import static org.mockito.Mockito.lenient;

/**
 * 보고서 실행 경로를 mock 위에 세운다 — 흘려 받는 실행({@code executeShapedStreaming})을 테스트가 {@link #streams} 로 stub 한다.
 * 실행기·sink 는 진짜라, 저장 칸이 mock 이어도 힙 한도 아래 결과는 전과 같은 모양으로 dataset 에 실린다.
 */
final class ReportRunnerStubs {

    static final int INLINE_ROW_LIMIT = 10_000;

    private ReportRunnerStubs() {
    }

    static ReportDatasetRunner runnerOver(FederationQueryExecutor executor, ReportDataStorageService store) {
        lenient().when(store.inlineRowLimit()).thenReturn(INLINE_ROW_LIMIT);
        return new ReportDatasetRunner(executor, store);
    }

    /** {@code exec} 의 행을 sink 로 흘리고 그 실행의 셰이핑 사실을 돌려준다. */
    static Answer<ShapedStream> streams(ShapedExecution exec) {
        return inv -> {
            SqlResult rows = exec.rows() != null ? exec.rows() : SqlResult.empty(List.of());
            SqlExecutor.RowBatchHandler sink = inv.getArgument(6);
            sink.onHeader(rows.columns());
            if (!rows.isEmpty()) {
                sink.onBatch(new ArrayList<>(rows.rows()));
            }
            return new ShapedStream(rows.columns(), exec.accessApplied(), exec.distortionContexts(),
                    exec.operatorMask(), exec.userMask(), List.of());
        };
    }
}
