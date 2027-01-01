package com.daquv.quvi.dto.sl;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.Map;

/**
 * 한 version 의 참조 — Expression·Join 이 SQL 분석기로 가리키는 Semantic Column·Semantic Table, 그리고 Semantic Column 마다 그것을 쓰는 수.
 * 키는 전부 논리 id 다.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ReferenceGraphDto {
    private Map<Long, RefCount> columns;
    private Map<Long, Refs> expressions;
    private Map<Long, Refs> joins;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class RefCount {
        /** join.expr / expression.expr 가 이 semantic column 의 column 을 참조하는 개수. */
        private int exprCount;
        /** EvalCase.goldSql 이 이 semantic column 의 column 을 참조하는 개수. */
        private int testCount;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Refs {
        private List<Long> columnIds;
        /** 참조 table 이 풀린 Semantic Table 과, 참조 Semantic Column 의 Semantic Table. */
        private List<Long> tableIds;
        /**
         * Semantic Column 으로 풀리지 않은 column 식별자 — 한정자가 없거나 한정자가 Semantic Table 로 풀리지 않는 것(소비 query 의 alias).
         * 저장 검사가 판정하지 않는 것이라 오류가 아니다.
         */
        private List<String> unchecked;
    }
}
