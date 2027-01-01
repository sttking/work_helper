package com.daquv.quvi.service.report;

import com.daquv.quvi.dto.report.DatasetInfo;
import com.daquv.quvi.dto.report.StoredRows;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.service.federation.FederationQueryExecutor;
import com.daquv.quvi.service.federation.FederationQueryExecutor.ShapedExecution;
import com.daquv.quvi.service.federation.FederationQueryExecutor.ShapedStream;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.access.AccessDisclosure;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * 보고서 dataset SQL 의 실행 — 결과를 힙에 모으지 않고 흘린다. 보고서 실행 경로(갱신·자동 갱신·저장·공유 열람·
 * 생성·SQL 편집 검사)는 전부 여기를 지난다. 결과는 자르지 않는다: 힙 한도를 넘으면 저장소로 흘리고 앞부분만 든다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ReportDatasetRunner {

    private final FederationQueryExecutor federationQueryExecutor;
    private final ReportDataStorageService dataStorageService;

    public Run run(String sql, DbSource dbConnection, String workflowId, String userId) {
        return run(sql, dbConnection, null, workflowId, userId);
    }

    /** @param universeId 보고서의 Universe — 문장을 그 Universe 의 Semantic Layer 로 푼다. null 이면 실행하는 사람으로 푼다 */
    public Run run(String sql, DbSource dbConnection, Long universeId, String workflowId, String userId) {
        ReportRowSink sink = new ReportRowSink(dataStorageService);
        ShapedStream stream;
        try {
            stream = federationQueryExecutor.executeShapedStreaming(sql, dbConnection, universeId, workflowId, userId,
                    FederationQueryExecutor.REPORT_STREAM_BATCH, sink);
        } catch (RuntimeException e) {
            sink.discard();
            throw e;
        }
        if (stream.sourceCut()) {
            // dataset 은 받은 행을 전체로 센다 — 담으면 행 수와 그 위의 계산이 오류 없이 틀린다.
            sink.discard();
            throw SqlExecutor.sourceCutRefusal();
        }
        ShapedExecution exec = new ShapedExecution(sink.head(stream.columns()), stream.accessApplied(),
                stream.distortionContexts(), stream.operatorMask(), stream.userMask());
        Run run = new Run(exec, sink, AccessDisclosure.of(stream.accessRules()));
        // 어느 실행이 큰 결과를 냈는지가 로그에서 바로 보이게 — 힙 사고를 되짚을 때 첫 단서다.
        log.info("[report-exec] 실행 완료 - workflowId={}, rows={}, storedApart={}",
                workflowId, run.totalRows(), sink.stored() != null);
        return run;
    }

    /**
     * 실행 1회. {@link #exec()} 의 행은 힙에 든 부분이다 — 전체 행 수는 {@link #totalRows()}.
     *
     * <p>계약: 쓰는 Run 은 {@link #applyTo} 로 dataset 에 싣고, 쓰지 않는 Run 은 {@link #discard} 한다 —
     * 안 하면 저장소 칸이 묵을 때까지 남는다.
     */
    public static final class Run {
        private final ShapedExecution exec;
        private final ReportRowSink sink;
        private final List<Map<String, Object>> accessRules;

        private Run(ShapedExecution exec, ReportRowSink sink, List<Map<String, Object>> accessRules) {
            this.exec = exec;
            this.sink = sink;
            this.accessRules = accessRules;
        }

        public ShapedExecution exec() {
            return exec;
        }

        public StoredRows stored() {
            return sink.stored();
        }

        public int totalRows() {
            StoredRows stored = sink.stored();
            return stored != null ? stored.totalRows() : exec.rows().rowCount();
        }

        public void applyTo(DatasetInfo ds) {
            ds.setRows(exec.rows(), sink.stored());
            ReportDatasetMasker.record(ds, exec);
            ds.setAccessRules(accessRules);
        }

        public void discard() {
            sink.discard();
        }
    }
}
