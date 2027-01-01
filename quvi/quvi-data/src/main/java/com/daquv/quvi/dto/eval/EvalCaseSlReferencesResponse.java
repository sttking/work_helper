package com.daquv.quvi.dto.eval;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.List;
import java.util.Map;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class EvalCaseSlReferencesResponse {

    private Long versionId;
    private Map<Integer, EvalRefs> references;
    /** 요청 {@code draftSqls} 와 같은 순서의 references. 요청이 싣지 않았으면 null. */
    private List<EvalRefs> drafts;

    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class EvalRefs {
        private List<String> tables;
        private List<ColumnRef> columns;
        /** 분석 실패 시 사유. 성공이면 null. */
        private String error;
        /**
         * 멀티턴 케이스의 후속 턴별 references. followUpTurns 인덱스와 정렬
         * (turns[0] = 후속 턴 1). 단일 턴 케이스면 null/빈 리스트. 각 원소는 그 턴 gold SQL 에서
         * 추출한 (tables, columns) — turn-0 은 이 객체의 tables/columns 필드가 담당(하위호환).
         */
        private List<EvalRefs> turns;
        /**
         * 같은 턴 pred SQL 의 references. 요청이 pred SQL 을 싣지 않았으면 null.
         * 여기서 {@code turns} 는 쓰지 않는다 — 턴 구조는 gold 쪽 한 곳에만 있다.
         */
        private EvalRefs predRefs;
    }

    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class ColumnRef {
        /** qualifier 없이 등장한 경우 null. */
        private String table;
        private String column;
    }
}
