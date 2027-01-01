package com.daquv.quvi.agent.tool.dto;

import java.util.List;

import com.daquv.quvi.dto.columnlabel.ColumnLabelSummaryDto;
import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 한 호출에 하나만 찬다 — 이력이면 {@code history}, 문구 묶음이면 {@code groups}, {@code columns} 를 준 호출은 {@code columns}, 아니면
 * {@code labels}. {@code total}·{@code page} 는 쪽으로 읽는 {@code labels}·{@code groups} 에만, {@code counts} 는 {@code labels} 에만 선다.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ListColumnLabelsData(
        String message,
        List<ColumnLabelView> columns,
        List<ColumnLabelRow> labels,
        List<ColumnLabelHistoryLine> history,
        List<Group> groups,
        Long total,
        Integer page,
        ColumnLabelSummaryDto counts) {

    public ListColumnLabelsData(String message, List<ColumnLabelView> columns, List<ColumnLabelRow> labels) {
        this(message, columns, labels, null, null, null, null, null);
    }

    public ListColumnLabelsData(String message, List<ColumnLabelView> columns, List<ColumnLabelRow> labels,
                                List<ColumnLabelHistoryLine> history) {
        this(message, columns, labels, history, null, null, null, null);
    }

    /** 같은 문구가 붙은 저장소 행 — 고른 상태와 검색어로 거르지 않은, 그 문구의 행 전부. */
    public record Group(String label, List<ColumnLabelRow> rows) {}
}
