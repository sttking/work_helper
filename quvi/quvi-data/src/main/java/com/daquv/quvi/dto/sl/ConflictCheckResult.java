package com.daquv.quvi.dto.sl;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ConflictCheckResult {
    private boolean hasConflicts;
    private List<ConflictEntry> conflicts;
    private SlDiffResult branchDiff;
    /**
     * 전체 entry 기준 EvalCase cascade preview. 부분 선택 시에는 별도
     * /sql-test-cascade-preview endpoint로 재계산.
     */
    private EvalCaseMergeCascadeDto evalCaseCascadePreview;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class ConflictEntry {
        private DiffCategory category;
        private String name;
        private String entryKey;
        private String description;
        private List<String> conflictingFields;
        private List<FieldConflict> fieldConflicts;
        /** 양쪽이 같은 identity 를 각각 새로 만든 충돌이면 TRUE, 아니면 null(필드가 실리지 않는다). */
        private Boolean bothAdded;
    }

    /**
     * 같은 필드 충돌 시 사용자가 ours/theirs 선택할 수 있도록
     * base/main/branch의 실제 값을 노출하는 DTO.
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class FieldConflict {
        private String field;
        private String baseValue;
        private String mainValue;
        private String branchValue;
    }
}
