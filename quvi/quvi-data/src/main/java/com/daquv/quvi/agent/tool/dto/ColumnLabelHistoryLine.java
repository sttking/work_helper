package com.daquv.quvi.agent.tool.dto;

import java.time.LocalDateTime;
import java.util.Objects;

import com.daquv.quvi.dto.columnlabel.ColumnLabelHistoryDto;
import com.fasterxml.jackson.annotation.JsonInclude;

/** Column Label 이력의 한 줄. {@code id} 는 바뀐 행의 id 다. 표시 타입은 바뀐 줄에만 선다. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ColumnLabelHistoryLine(
        Long id,
        String column,
        String action,
        String labelBefore,
        String labelAfter,
        String statusBefore,
        String statusAfter,
        String displayTypeBefore,
        String displayTypeAfter,
        String actor,
        LocalDateTime changedAt) {

    public static ColumnLabelHistoryLine of(ColumnLabelHistoryDto dto) {
        boolean typeChanged = !Objects.equals(dto.getDisplayTypeBefore(), dto.getDisplayTypeAfter());
        return new ColumnLabelHistoryLine(dto.getColumnLabelId(), dto.getColumnName(), dto.getAction(),
                dto.getLabelBefore(), dto.getLabelAfter(), dto.getStatusBefore(), dto.getStatusAfter(),
                typeChanged ? dto.getDisplayTypeBefore() : null, typeChanged ? dto.getDisplayTypeAfter() : null,
                dto.getActor(), dto.getChangedAt());
    }
}
