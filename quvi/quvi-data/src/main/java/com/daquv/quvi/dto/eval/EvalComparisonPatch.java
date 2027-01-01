package com.daquv.quvi.dto.eval;

import java.util.List;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 결과 비교 설정의 부분 변경 — null 인 칸은 그대로 둔다. 질문·Gold SQL·다른 칸은 여기서 바뀌지 않는다.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class EvalComparisonPatch {
    private List<Integer> conditionCols;
    private Boolean ignoreRowOrder;
    private Boolean ignoreColumnOrder;
    private Boolean allowExtraColumn;
    private Boolean allowWiderRange;
    private Boolean codeLabelEquivalent;
    private Double tolerance;

    public boolean isEmpty() {
        return conditionCols == null && ignoreRowOrder == null && ignoreColumnOrder == null
                && allowExtraColumn == null && allowWiderRange == null
                && codeLabelEquivalent == null && tolerance == null;
    }
}
