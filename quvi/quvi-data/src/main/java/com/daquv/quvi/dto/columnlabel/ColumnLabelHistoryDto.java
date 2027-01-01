package com.daquv.quvi.dto.columnlabel;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Getter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ColumnLabelHistoryDto {
    private Long id;
    private Long columnLabelId;
    private String columnName;
    private String action;
    private String labelBefore;
    private String labelAfter;
    private String displayTypeBefore;
    private String displayTypeAfter;
    private String statusBefore;
    private String statusAfter;
    private String actor;
    private LocalDateTime changedAt;
}
