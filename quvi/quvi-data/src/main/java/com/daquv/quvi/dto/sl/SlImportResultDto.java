package com.daquv.quvi.dto.sl;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SlImportResultDto {
    private int tablesCreated;
    private int tablesSkipped;
    private int tablesVerified;
    private int columnsCreated;
    private int columnsSkipped;
    private int columnsDeprecated;
    private int commentsChanged;
    private int cascadeExpressions;
    private int cascadeJoins;
    private int cascadeTests;
    /** 이 import 가 새로 남긴 것만 — import 전에도 있던 issue 는 싣지 않는다. */
    private SlValidationResult newValidationIssues;
}
