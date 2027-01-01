package com.daquv.quvi.dto.eval;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.util.List;

@Getter
@NoArgsConstructor
@AllArgsConstructor
public class EvalCaseListResponse {
    private Long universeId;
    private List<EvalCaseItem> tests;

    /**
     * 이 Universe 의 전역 폴백값. 케이스 항목이 null 이면 실제 채점에 쓰이는 값이 이것이라,
     * 목록·편집 화면이 상속값을 숫자로 그릴 수 있다.
     */
    private GlobalEvalSettings globalEvalSettings;

    /** 이 목록을 읽은 version. 케이스의 id 는 이 version 의 행이다. */
    private Long versionId;

    /** 이 version 에 Eval Case 를 쓸 수 있나 — 살아 있는 Branch 만 된다. 화면이 쓰기 버튼을 잠그는 근거. */
    private boolean writable;

    @Getter
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class EvalCaseItem {
        private Integer id;
        /** version 을 가로지르는 이 Eval Case 의 신원 — id 는 version 마다 다르다. */
        private String caseKey;
        /** version-local 표시 번호 (사람·agent 공용 reference). id 는 내부 join key. */
        private Integer displayNo;
        private String inputQuestion;
        private String goldSql;
        /**
         * turn-0 gold 가 돌 소스(binding). 저작 화면이 지목한 값이거나, 소스가 하나뿐이라 유도된 값.
         * null 은 지목이 필요한데 아직 없다는 뜻이다 — 그 케이스는 실행 시점에 거부된다.
         */
        private Long goldSourceId;
        /** 가리키는 Eval Profile 이름. null 이면 실행한 사람의 Request Attribute 로 돈다. */
        private String evalProfile;
        private Boolean starterDraw;
        /** 이 Eval Case 를 통과해야 하는 가장 낮은 Effort Preset. null 이면 정하지 않았다 — 단계 판정에 들지 않는다. */
        private String passLevel;
        /** 사람이 정한 Eval 의 쪽({@code train}·{@code heldOut}). null 이면 자동 — 실제 쪽은 {@link #effectiveEvalSplit}. */
        private String evalSplit;
        private String effectiveEvalSplit;
        /**
         * 대체 gold SQL 리스트. quvi_text_store(field_name="altGoldSqls") JSON 에서 복원.
         * 비어있으면 대체 없음. 편집기가 대체 gold 를 로드/저장하는 원본.
         */
        private List<AltGoldSql> altGoldSqls;
        private List<Integer> conditionCols;
        private Boolean ignoreRowOrder;
        private Boolean ignoreColumnOrder;
        private Boolean allowExtraColumn;
        private Boolean allowWiderRange;
        private Boolean codeLabelEquivalent;
        private Double tolerance;
        private Long maxNl2sqlTimeMs;
        private Long maxSqlExecTimeMs;
        private Integer maxTotalToolCalls;
        private List<EvalCaseRequest.ToolLimit> toolLimits;
        /** 케이스 자유 설명. quvi_text_store(field_name="description")에서 조회. */
        private String description;
        /**
         * 멀티턴 후속 턴 리스트. quvi_text_store(field_name="followUpTurns") JSON 에서 복원.
         * 비어있으면 단일 턴 케이스. 편집기가 후속 턴을 로드/저장하는 원본.
         */
        private List<FollowUpTurn> followUpTurns;
        /**
         * turn-0 의 기대 종류. null=미선언=PRODUCES_SQL(기존 케이스). 수정 모달 prefill 원본.
         */
        private OutcomeType outcomeType;
        /** turn-0 의 기대 Trajectory·Prohibited Call. quvi_text_store(field_name="turn0Trajectory") JSON 에서 복원. */
        private TrajectoryExpectation trajectory;
    }
}
