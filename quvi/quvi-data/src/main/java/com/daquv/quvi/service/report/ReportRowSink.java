package com.daquv.quvi.service.report;

import com.daquv.quvi.dto.report.StoredRows;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.service.sql.SqlExecutor;

import java.util.ArrayList;
import java.util.List;

/**
 * 보고서 실행 1회의 행을 받는다 — 힙 한도까지는 들고, 넘는 순간 든 것까지 저장소 칸에 쓰고 이후 batch 는
 * 받는 대로 흘린다. 힙에는 앞부분(한도만큼)만 남는다. 행은 자르지 않는다: 한도를 넘은 결과는 전부 저장소에 있다.
 *
 * <p>수명: 실행이 실패하거나 결과를 쓰지 않기로 하면 {@link #discard} 로 칸을 버린다. 쓰기로 한 칸은
 * 저장({@code ReportDataStorageService.saveDatasets*})이 소유 칸으로 옮긴다.
 */
final class ReportRowSink implements SqlExecutor.RowBatchHandler {
    private final ReportDataStorageService store;
    private final int inlineLimit;
    private List<ColumnHeader> header = List.of();
    private List<Object[]> head = new ArrayList<>();
    private String ref;
    private int total;

    ReportRowSink(ReportDataStorageService store) {
        this.store = store;
        this.inlineLimit = store.inlineRowLimit();
    }

    @Override
    public void onHeader(List<ColumnHeader> columns) {
        header = columns != null ? columns : List.of();
    }

    @Override
    public void onBatch(List<Object[]> batch) {
        if (batch == null || batch.isEmpty()) {
            return;
        }
        if (ref != null) {
            store.appendRows(ref, total, batch);
            total += batch.size();
            return;
        }
        head.addAll(batch);
        total += batch.size();
        if (head.size() > inlineLimit) {
            ref = store.openRows();
            store.appendRows(ref, 0, head);
            head = new ArrayList<>(head.subList(0, inlineLimit));
        }
    }

    /** 힙에 남은 행 — 한도 아래면 전부, 넘었으면 앞부분이다. 헤더는 흐름이 끝난 뒤 확정된 것을 받는다. */
    SqlResult head(List<ColumnHeader> columns) {
        return new SqlResult(columns != null ? columns : header, head);
    }

    /** 행이 저장소에 따로 있으면 그 좌표, 힙에 다 들었으면 null. */
    StoredRows stored() {
        return ref == null ? null : new StoredRows(ref, total);
    }

    void discard() {
        if (ref != null) {
            store.discardRows(ref);
            ref = null;
        }
    }
}
