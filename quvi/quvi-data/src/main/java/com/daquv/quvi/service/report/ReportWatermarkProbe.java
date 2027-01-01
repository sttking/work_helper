package com.daquv.quvi.service.report;

import com.daquv.quvi.dto.report.ReportRefreshPolicy;
import com.daquv.quvi.dto.report.WatermarkTarget;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.service.federation.FederationQueryExecutor;
import com.daquv.quvi.service.sql.SqlExecutor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * 워터마크 측정 — "데이터가 바뀌었나"만 묻고 보고서 데이터는 읽지 않는다.
 *
 * <p>대상마다 {@code SELECT COUNT(*)[, {expr}] FROM {table}} 하나를 따로 쏜다. 전부 ANSI 이고
 * 방언별 분기가 없는 것이 이 클래스의 존재 이유다 — 여기 분기가 생기면 지원 방언 수만큼 유지비가
 * 곱해진다. 방언 고유의 싼 경로(BigQuery {@code INFORMATION_SCHEMA.PARTITIONS} 등)는 이 fallback
 * 위에 소스별 opt-in 으로 얹을 자리이지, 이 문장을 대체하지 않는다.
 *
 * <p><b>여러 대상을 {@code UNION ALL} 로 묶지 않는다</b> — Branch 마다 워터마크 타입이 갈리면
 * (timestamp vs 숫자) Oracle 이 타입 불일치로 거부하고, 맞추려는 {@code CAST} 문법이 또 방언마다
 * 갈린다. 왕복이 대상 수만큼 늘지만 건당 ms 단위이고, 그 대가로 방언 분기가 0 이다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReportWatermarkProbe {

    /** 대상 하나의 측정. 부하 상한은 <b>대상별로</b> 판정돼야 어느 테이블이 느린지 말해 줄 수 있다. */
    public record Measurement(String table, String fingerprint, long elapsedMs) {}

    /** {@code fingerprint} 는 대상 전부를 이어 붙인 비교 전용 불투명 문자열이다 — 파싱하지 말 것. */
    public record Result(String fingerprint, List<Measurement> measurements) {}

    /** 측정 실패. 메시지는 소유자에게 보일 수 있는 문장만 담는다 — 드라이버 원문은 cause 에만 있다. */
    public static final class Failure extends IllegalStateException {
        Failure(String message) {
            super(message);
        }

        Failure(String message, Throwable cause) {
            super(message, cause);
        }
    }

    private final FederationQueryExecutor federationQueryExecutor;

    /**
     * 대상 전부를 순서대로 측정한다. 하나라도 실패하면 전체가 실패다 — 일부만 읽고 "변경 없음"을
     * 결론지으면 못 읽은 테이블의 변경이 조용히 사라진다.
     *
     * @param sources 이 보고서의 dataset 들이 도는 좌표 전부 — 대상마다 그것을 읽는 dataset 의 좌표에서 잰다
     *
     * @throws IllegalArgumentException 대상 식별자가 단일 문장 규약을 벗어나거나, 대상의 좌표가 지금 보고서의
     *                                  좌표 가운데 없을 때
     * @throws Failure                  실행이 실패하거나 결과가 비었을 때 — 호출자가 "변경 없음"과
     *                                  구분해야 한다(실패를 변경 없음으로 접으면 영영 안 갱신된다)
     */
    public Result measure(ReportRefreshPolicy policy, List<DbSource> sources, String workflowId,
                          String userId) {
        return measureTargets(policy.usableProbes(), sources, workflowId, userId);
    }

    /** {@link #measure(ReportRefreshPolicy, List, String, String)} 와 같다 — 감시 대상을 정책이 아닌 곳(옮긴 앱의 트리거)에서 받는다. */
    public Result measureTargets(List<WatermarkTarget> targets, List<DbSource> sources, String workflowId,
                                 String userId) {
        if (targets.isEmpty()) {
            throw new IllegalArgumentException("no watch table is configured");
        }
        List<Measurement> measurements = new ArrayList<>();
        StringBuilder combined = new StringBuilder();
        for (WatermarkTarget t : targets) {
            Measurement m = measureOne(t, sources, workflowId, userId);
            measurements.add(m);
            if (combined.length() > 0) combined.append("//");
            combined.append(m.table()).append('=').append(m.fingerprint());
        }
        return new Result(combined.toString(), measurements);
    }

    private Measurement measureOne(WatermarkTarget watch, List<DbSource> sources,
                                   String workflowId, String userId) {
        String table = requireSingleStatement(watch.getTable(), "Watch table");
        // 식은 선택항이다 — 시각 컬럼이 없는 테이블은 행 수만으로 감시한다(덜 정확하되 안 틀린다).
        String expr = blank(watch.getExpression())
                ? null : requireSingleStatement(watch.getExpression(), "Watch expression");
        String sql = expr == null
                ? "SELECT COUNT(*) AS probe_cnt FROM " + table
                : "SELECT COUNT(*) AS probe_cnt, " + expr + " AS probe_wm FROM " + table;
        DbSource target = sourceOf(watch, table, sources);

        long start = System.nanoTime();
        FirstRow first = new FirstRow();
        try {
            federationQueryExecutor.executeShapedStreaming(sql, target, workflowId, userId,
                    FederationQueryExecutor.REPORT_STREAM_BATCH, first);
        } catch (Exception e) {
            throw new Failure("watermark query on " + table + " failed: " + RefreshFailureReason.of(e), e);
        }
        long elapsedMs = (System.nanoTime() - start) / 1_000_000L;

        if (first.row == null) {
            throw new Failure("watermark query on " + table + " returned no rows");
        }
        StringBuilder fp = new StringBuilder();
        for (Object cell : first.row) {
            if (fp.length() > 0) fp.append('|');
            fp.append(cell == null ? " " : cell.toString());
        }
        return new Measurement(table, fp.toString(), elapsedMs);
    }

    /**
     * 저장된 좌표가 지금 보고서의 좌표 가운데 없으면 다른 소스로 대신 돌리지 않는다 — 그 소스에서는 실패하거나,
     * 같은 이름의 다른 테이블을 재고 "변경 없음"이라 답해 갱신이 조용히 멈춘다.
     */
    private static DbSource sourceOf(WatermarkTarget watch, String table, List<DbSource> sources) {
        if (sources == null || sources.isEmpty()) {
            throw new Failure("no database connection to run the watermark query on " + table);
        }
        if (watch.getSourceId() == null) return sources.get(0);
        for (DbSource source : sources) {
            if (watch.getSourceId().equals(source.getId())) return source;
        }
        throw new IllegalArgumentException("no dataset of this report reads " + table
                + " at the source it was chosen on any more — choose the watch tables again");
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    /**
     * 사용자가 고른 식별자가 문장 하나 안에 머무는지의 최소 검사. 권한 경계가 아니다 — 이 사람은
     * 어차피 자기 Universe 안에서 임의 SQL 을 저작할 수 있다(bookmark). 저장된 값이 Semantic Layer 를
     * 안 거쳐 들어왔을 때(옛 정책·손편집 JSON) 문장이 둘이 되는 것을 막는 위생 검사다.
     */
    private String requireSingleStatement(String fragment, String what) {
        if (blank(fragment)) {
            throw new IllegalArgumentException(what + " is empty");
        }
        String trimmed = fragment.trim();
        if (trimmed.length() > 200) {
            throw new IllegalArgumentException(what + " is longer than 200 characters");
        }
        if (trimmed.contains(";") || trimmed.contains("--") || trimmed.contains("/*")) {
            throw new IllegalArgumentException(
                    what + " must not contain a statement separator or comment (; -- /*)");
        }
        return trimmed;
    }

    /** 지문은 첫 줄로 정해진다 — 그 뒤 행은 들지 않는다. */
    private static final class FirstRow implements SqlExecutor.RowBatchHandler {
        private Object[] row;

        @Override
        public void onHeader(List<ColumnHeader> columns) {
        }

        @Override
        public void onBatch(List<Object[]> batch) {
            if (row == null && batch != null && !batch.isEmpty()) {
                row = batch.get(0);
            }
        }
    }
}
