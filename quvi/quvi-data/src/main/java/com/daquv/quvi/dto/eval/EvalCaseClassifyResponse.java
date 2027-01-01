package com.daquv.quvi.dto.eval;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.List;
import java.util.Map;

// 분석 실패 test는 UNCLASSIFIED_GROUP_KEY로 묶인다.
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class EvalCaseClassifyResponse {

    public static final String UNCLASSIFIED_GROUP_KEY = "unclassified";

    private ClassifyAxis axis;
    private Long versionId;
    private List<EvalGroup> groups;
    private Map<Integer, String> evalCaseIdToGroupKey;

    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class EvalGroup {
        private String groupKey;
        private String label;
        private Integer testCount;
        private List<Integer> evalCaseIds;
    }
}
