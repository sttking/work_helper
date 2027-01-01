package com.daquv.quvi.dto.sl;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * merge 가 main 에서 지우는 Semantic Table·Semantic Column 을 Gold SQL 이 참조하는 Eval Case 목록 — merge 전에 보여 주는 영향이다.
 * merge 는 Semantic Layer 변경 때문에 Eval Case 를 지우거나 고치지 않는다. 깨진 Eval Case 는 사람이 Branch 에서 고쳐
 * 같은 PR 에 싣는다.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class EvalCaseMergeCascadeDto {

    private Long universeId;
    private List<AffectedTest> affected;

    public boolean isEmpty() {
        return affected == null || affected.isEmpty();
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class AffectedTest {
        private Integer evalCaseId;
        /** main 의 display_no — 사람·agent 에게 보이는 번호는 이것이다. evalCaseId 는 내부 join 키라 표면에 내지 않는다. */
        private Integer displayNo;
        private String inputQuestion;
        private String reason;          // "Semantic Table 'X' 삭제", "Semantic Column 'Y.Z' 삭제" 등 사람용 설명
        private String deletedEntityKey; // diff entryKey (e.g. "table:foo", "column:foo.bar")
        /** 이 Branch 가 그 Eval Case 를 함께 고치거나 지운다 — gold 수정이 같은 PR 에 실려 있다. */
        private Boolean fixedInBranch;
    }
}
