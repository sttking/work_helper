package com.daquv.quvi.service.sql;

import java.util.List;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.exception.ResultRowCapExceededException;

/**
 * DB Source 의 결과 행 상한 판정 — 넘는 결과는 통째로 거절하고 앞 행만 넘기지 않는다. 판정은 {@link SqlExecutor} 의 실행 경로가
 * 행을 넘기기 <b>전에</b> 한다: 넘긴 행은 거둘 수 없다.
 */
public final class ResultRowCap {

    /** 상한이 없음. */
    public static final long NONE = 0L;

    private ResultRowCap() {
    }

    /** 이 문장이 이 DB Source 에서 받을 상한 — 사람·에이전트가 쓴 문장에만 걸린다. 없으면 {@link #NONE}. */
    public static long of(ExecutableSql executable, DbSource source) {
        if (executable == null || source == null || !executable.authored()) {
            return NONE;
        }
        Long cap = source.getResultRowCap();
        return cap == null || cap <= 0 ? NONE : cap;
    }

    /** @throws ResultRowCapExceededException {@code rows} 가 상한을 넘을 때 */
    public static void check(long cap, long rows) {
        if (cap > NONE && rows > cap) {
            throw new ResultRowCapExceededException(cap);
        }
    }

    /** 받은 행 수가 상한에 닿았는데 소스가 뒤에 더 있다고 밝혔으면, 결과는 상한을 넘는다. */
    static void checkCut(long cap, long received, boolean sourceTruncated) {
        check(cap, sourceTruncated && received >= cap ? received + 1 : received);
    }

    /** 행을 세며 넘기는 handler — 상한을 넘는 batch 는 넘기지 않고 거절한다. 상한이 없으면 {@code handler} 그대로. */
    static SqlExecutor.RowBatchHandler counting(long cap, SqlExecutor.RowBatchHandler handler) {
        return cap > NONE ? new Counting(cap, handler) : handler;
    }

    private static final class Counting implements SqlExecutor.RowBatchHandler {

        private final long cap;
        private final SqlExecutor.RowBatchHandler delegate;
        private long seen;

        Counting(long cap, SqlExecutor.RowBatchHandler delegate) {
            this.cap = cap;
            this.delegate = delegate;
        }

        @Override
        public void onHeader(List<ColumnHeader> columns) throws Exception {
            delegate.onHeader(columns);
        }

        @Override
        public void onTotalRows(long totalRows) throws Exception {
            check(cap, totalRows);
            delegate.onTotalRows(totalRows);
        }

        @Override
        public void onBatch(List<Object[]> batch) throws Exception {
            seen += batch.size();
            check(cap, seen);
            delegate.onBatch(batch);
        }

        @Override
        public boolean wantsMore() {
            return delegate.wantsMore();
        }

        @Override
        public int tailRows() {
            return delegate.tailRows();
        }

        @Override
        public void onRestSkipped(long totalRows, List<Object[]> lastRows) throws Exception {
            check(cap, totalRows);
            delegate.onRestSkipped(totalRows, lastRows);
        }
    }
}
