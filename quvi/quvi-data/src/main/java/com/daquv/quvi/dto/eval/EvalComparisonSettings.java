package com.daquv.quvi.dto.eval;

import java.util.List;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Eval Case 하나의 결과 비교 설정. null 은 "전역 설정을 따름" 이다({@code conditionCols} 만은 "선언 없음").
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class EvalComparisonSettings {
    private Integer id;
    private Integer displayNo;
    private String question;
    private List<Integer> conditionCols;
    private Boolean ignoreRowOrder;
    private Boolean ignoreColumnOrder;
    private Boolean allowExtraColumn;
    private Boolean allowWiderRange;
    private Boolean codeLabelEquivalent;
    private Double tolerance;
}
