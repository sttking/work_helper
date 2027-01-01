package com.daquv.quvi.service.report;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.service.federation.FederationQueryExecutor;
import com.daquv.quvi.service.federation.FederationQueryExecutor.ShapedExecution;
import com.daquv.quvi.service.federation.FederationQueryExecutor.ShapedStream;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.access.AccessShaper;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/**
 * SELECT 를 이 사람으로 한 번 돌려 앞 행만 가려서 들고 행 수는 끝까지 센다 — Data Endpoint 와 event 조건이 함께 지나는 길이다.
 * 행은 받는 쪽을 모르므로 가장 센 쪽(일반 사용자용)으로 가린다. 둘이 따로 들면 구독자가 보는 것과 앱이 받는 것이 소리 없이 갈린다.
 *
 * <p>함정: 결과를 힙에 모으지 않는다 — 전체 행 수를 미리 아는 원천은 앞 행이 차면 남은 page 를 받지 않는다.
 */
@Component
@RequiredArgsConstructor
public class MaskedHeadRunner {

    private final FederationQueryExecutor federationQueryExecutor;
    private final ReportDatasetMasker datasetMasker;

    public Held run(String sql, DbSource connection, String userId, String workflowId, int keep) {
        return run(sql, connection, userId, workflowId, 0, keep, null);
    }

    /**
     * 앞 {@code skip} 행을 건너뛰고 그다음 {@code keep} 행을 든다 — 한 번의 실행 안의 쪽이다. {@code every} 가 있으면 결과의 모든
     * 행(건너뛴 행 포함, 가리기 전)을 순서대로 한 번씩 받고, 그러려면 끝까지 읽어야 하므로 전체 행 수를 미리 아는 원천도 남은 page 를
     * 받는다.
     */
    public Held run(String sql, DbSource connection, String userId, String workflowId, int skip, int keep,
                    Consumer<Object[]> every) {
        HeadSink sink = new HeadSink(skip, keep, every);
        ShapedStream stream = federationQueryExecutor.executeShapedStreaming(sql, connection, workflowId, userId,
                FederationQueryExecutor.REPORT_STREAM_BATCH, sink);
        // 라벨이 덮인 컬럼의 헤더 정정은 흐름이 끝나야 나온다 — 헤더는 반환값의 것을 쓴다.
        SqlResult head = new SqlResult(stream.columns(), sink.head);
        ShapedExecution exec = new ShapedExecution(head, stream.accessApplied(), stream.distortionContexts(),
                stream.operatorMask(), stream.userMask());
        return new Held(datasetMasker.forAgent(head, exec), sink.total, stream.sourceCut(), stream.accessApplied(),
                stream.distortionContexts(), stream.accessRules(), stream.queryBreakdown());
    }

    /**
     * 실행 1회.
     *
     * @param head      가린 행 — 건너뛴 뒤의 많아도 {@code keep} 개
     * @param totalRows 결과의 전체 행 수. {@code sourceCut} 이면 받은 행까지만 센 수다
     * @param sourceCut 소스가 앞 행만 돌려주고 뒤에 더 있다고 밝혔다 — 행 수를 쓰는 호출자는 거부하거나 "더 있음" 으로 넘긴다
     * @param queryBreakdown 실행한 문장의 절별 분해 — {@code deep} 을 품는다. 없으면 null
     */
    public record Held(SqlResult head, long totalRows, boolean sourceCut, boolean accessApplied,
                       Set<String> distortionContexts, List<AccessShaper.AppliedRule> accessRules,
                       JsonNode queryBreakdown) {
    }

    private static final class HeadSink implements SqlExecutor.RowBatchHandler {
        private final int skip;
        private final int keep;
        private final Consumer<Object[]> every;
        private final List<Object[]> head = new ArrayList<>();
        private long total;

        private HeadSink(int skip, int keep, Consumer<Object[]> every) {
            this.skip = skip;
            this.keep = keep;
            this.every = every;
        }

        @Override
        public void onHeader(List<ColumnHeader> columns) {
        }

        @Override
        public void onBatch(List<Object[]> batch) {
            if (batch == null) {
                return;
            }
            for (Object[] row : batch) {
                if (every != null) {
                    every.accept(row);
                }
                if (total >= skip && head.size() < keep) {
                    head.add(row);
                }
                total++;
            }
        }

        @Override
        public boolean wantsMore() {
            return every != null || head.size() < keep;
        }

        @Override
        public void onRestSkipped(long totalRows, List<Object[]> lastRows) {
            total = totalRows;
        }
    }
}
