package com.daquv.quvi.agent.tool.dto;

import com.daquv.quvi.dto.columnlabel.ColumnLabelDto;
import com.fasterxml.jackson.annotation.JsonInclude;

/** Column Label 저장소의 한 행. {@code reviewedBy} 가 {@code auto-gate} 면 agent 가 지어 자동으로 쌓은 것이다. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ColumnLabelRow(
        Long id,
        String column,
        String label,
        String status,
        String reviewedBy) {

    public static ColumnLabelRow of(ColumnLabelDto dto) {
        return new ColumnLabelRow(dto.getId(), dto.getColumnName(), dto.getLabel(), dto.getStatus(),
                dto.getReviewedBy());
    }
}
