package com.daquv.quvi.dto.eval;

import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.List;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class EvalCaseRequest {
    private String inputQuestion;
    private String goldSql;

    /**
     * 대체 gold SQL 리스트. null/빈 리스트면 대체 없음(주 goldSql 만). 동일 의미를 다른 컬럼/필터로
     * 표현하는 정당한 변형(예: {@code item_category='소재'} vs {@code gbn_name LIKE '%소재%'})을 담아,
     * pred 가 주 gold 또는 임의의 대체 gold 결과와 동치면 PASS 로 인정한다. quvi_text_store(field_name=
     * "altGoldSqls")에 JSON 문자열 배열로 분할 저장 — 별도 테이블 없음.
     */
    private List<AltGoldSql> altGoldSqls;

    /**
     * turn-0 gold 가 실행될 소스(binding). 대체 gold 들도 이 좌표를 쓴다 — 같은 질문의 다른 정답이라
     * 소스가 갈릴 수 없다. null 이면 저장 시점에 Universe 에서 유도하고(소스가 하나일 때),
     * 편집 요청이 값을 안 실으면 저장돼 있던 좌표를 지우지 않는다.
     */
    private Long goldSourceId;

    /**
     * 이 Eval Case 를 돌릴 Eval Profile 이름. 편집 요청에서 {@code null} 은 저장값을 그대로 두고 {@code ""} 은 지운다 —
     * 이 칸을 모르는 호출자(Suggestion 덮어쓰기·옛 화면)의 편집 한 번에 Profile 이 사라지지 않게.
     */
    private String evalProfile;

    /** Starter Question 의 Gold 뽑기에 넣을지. {@code null} 은 등록이면 넣고, 편집이면 저장값을 그대로 둔다. */
    private Boolean starterDraw;

    /** Pass 단계(Effort Preset 이름). 편집에서 {@code null} 은 저장값을 그대로 두고 {@code ""} 은 지운다. */
    private String passLevel;

    /**
     * Eval 의 쪽 — {@code train}·{@code heldOut}. 편집에서 {@code null} 은 저장값을 그대로 두고 {@code ""}·{@code auto} 는
     * 자동(case_key 로 정함)으로 되돌린다.
     */
    private String evalSplit;

    private List<Integer> conditionCols;
    private Boolean ignoreRowOrder;
    private Boolean ignoreColumnOrder;
    private Boolean allowExtraColumn;
    private Boolean allowWiderRange;
    private Boolean codeLabelEquivalent;
    private Double tolerance;

    // 성능 임계값. 모두 nullable — null이면 해당 axis 검증을 글로벌 default로 fallback.
    private Long maxNl2sqlTimeMs;
    private Long maxSqlExecTimeMs;
    private Integer maxTotalToolCalls;

    /** per-tool 호출 횟수 한도. 빈 리스트면 per-tool 제약 없음. */
    private List<ToolLimit> toolLimits;

    /** 케이스 자유 설명. nullable. quvi_text_store(field_name="description")에 분할 저장. */
    private String description;

    /**
     * 등록 질문이 원 발화가 아닐 때(검수에서 재작성을 승인) 그 원 발화. 질문이 발화 그대로면 null.
     * 계약: 승급 근거와 같이 <b>등록을 부르는 코드가 채우고 요청 본문에서는 받지 않는다</b>.
     */
    @JsonIgnore
    private String sourceUtterance;

    /**
     * 멀티턴 후속 턴 리스트. null/빈 리스트면 단일 턴(오늘과 동일). 비어있지 않으면
     * turn-0(위 inputQuestion/goldSql) 뒤에 순서대로 이어진다. quvi_text_store(field_name=
     * "followUpTurns")에 JSON 배열로 분할 저장 — 별도 테이블 없음.
     */
    private List<FollowUpTurn> followUpTurns;

    /**
     * turn-0(초기 발화)의 기대 trajectory 종류. <b>null=미선언=PRODUCES_SQL</b> — 미선언 케이스는
     * sessionless 단일 호출 경로를 탄다. PRODUCES_SQL 이외를 선언한
     * 케이스만 턴 축 경로로 승격된다 — <b>선언 자체가 opt-in 스위치</b>이며 전역 토글은 없다.
     */
    private OutcomeType outcomeType;

    /**
     * turn-0 의 기대 Trajectory·Prohibited Call. quvi_text_store(field_name="turn0Trajectory")에 JSON 으로
     * 분할 저장 — 후속 턴은 각 턴 객체가 같은 이름 필드로 들고 있다.
     */
    private TrajectoryExpectation trajectory;

    public OutcomeType effectiveOutcomeType() {
        return OutcomeType.effective(outcomeType);
    }

    public boolean requiresGold() {
        return effectiveOutcomeType().requiresGold();
    }

    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ToolLimit {
        private String toolName;
        private Integer maxCount;
    }
}
