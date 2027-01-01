package com.daquv.quvi.dto.eval;

import com.daquv.quvi.dto.query.ExecutionRewrite;
import com.daquv.quvi.dto.eval.EvalRunCaseComparisonDto.Bucket;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import java.util.List;

/**
 * 멀티턴 eval 케이스에서 한 턴의 평가 결과(요약).
 *
 * <p>단일 턴 케이스는 turnResults 를 채우지 않는다(null). 멀티턴 케이스는 turn-0(초기 질문) 부터
 * 각 후속 턴까지 순서대로 담고, 케이스 전체 pass 는 전 턴 overallPassed 의 AND 다.</p>
 */
// 저장된 turnResults JSON 에는 이 class 에 없는 키가 남아 있다 — 모르는 키에 터지면 옛 결과의 턴 카드가 통째로 사라진다.
@JsonIgnoreProperties(ignoreUnknown = true)
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder(toBuilder = true)
public class TurnOutcome {
    /** 0-based 턴 인덱스. 0 = 초기 질문(turn-0), 1.. = 후속 턴. */
    private int turnIndex;
    private String question;
    private String predSql;
    private String goldSql;
    /** 이 턴 gold 의 변형 내역 — 턴별 gold 가 다르므로 턴별로 담는다({@link ExecutionRewrite}). */
    private List<ExecutionRewrite> goldRewrites;
    /** gold 의 실행문 — 날짜 토큰·Code Mapping 을 마친 권한 셰이핑 전 본문. null: 조각으로 나뉘어 돈 gold 이거나 옛 run. */
    private String goldUnshapedSql;
    /** 이 턴 pred(agent 원문)의 변형 내역. */
    private List<ExecutionRewrite> predRewrites;
    /** pred 의 실행문 — SL 전개·Code Mapping 을 마친 권한 셰이핑 전 본문. null: 실행되지 않았거나 옛 run. */
    private String predUnshapedSql;
    /** 응답의 {@code text} — 되묻는 글·SQL 없이 끝난 agent 의 글·오류. 채점하지 않는다. */
    private String finalAnswer;
    private Boolean overallPassed;
    private Boolean resultPassed;
    private String resultFailReason;
    /** 이 턴의 Time 축 — SQL 을 기대한 턴에서만 잰다. 비 SQL 기대 턴·재지 않은 턴, 이 값이 생기기 전에 저장된 run 은 null. */
    private Boolean timePassed;
    private String timeFailReason;
    /** 이 턴의 Trajectory 축 — 모든 턴이 탄다. 이 값이 생기기 전에 저장된 run 은 null. */
    private Boolean trajectoryPassed;
    private String trajectoryFailReason;
    /** Result 축의 판정({@link Verdict}). 축이 비활성인 턴은 null. */
    private Verdict resultVerdict;
    private String verdictDetail;
    /** 이 턴이 대체 gold 로 통과했으면 그 1-based 번호 — 대체 gold 는 turn-0 에만 걸린다. 옛 run 의 저장분에는 없다. */
    private Integer matchedGoldVariant;
    private String matchedGoldReason;
    /** 이 턴 Result 축의 실패 분류. 통과했거나 축이 비활성인 턴, 이 값이 생기기 전에 저장된 run 은 null. */
    private SqlEvalResult.Category resultCategory;
    /**
     * Outcome-type 축 — 이 발화의 기대/실제 trajectory 종류 + 일치 여부.
     * outcomeExpected: 케이스 저작이 선언(turn-0 및 미선언 후속턴 = PRODUCES_SQL).
     * outcomeActual: 응답(status/sql)에서 분류(ERROR 포함 가능).
     * outcomeTypePassed: actual==expected. false 면 이 턴 실패(기대 SQL인데 ASKS_CLARIFICATION 이면 여기서 걸림 — proxy-collapse 가드).
     */
    private OutcomeType outcomeExpected;
    private OutcomeType outcomeActual;
    private Boolean outcomeTypePassed;
    /**
     * session 구동 멀티턴에선 mid-sequence ASKS_CLARIFICATION 이 다음 발화로 자동 재개(implicit resume)되므로 pending break 가
     * 없다 — 항상 false. (단일턴 ReQuestion resume 경로는 이 DTO 를 쓰지 않는다.)
     */
    private boolean pending;
    private String error;

    /**
     * 이 턴의 gold/pred 실행 결과 미리보기 (head5+tail5, preview cap이 턴별로 적용).
     * viewer가 후속 턴마다 turn-0과 동일한 결과표를 그리는 소스. turnResults JSON에 함께 영속된다.
     * 결과 없음/에러/pending 턴은 null.
     */
    private ResultPreview goldResultPreview;
    private ResultPreview predResultPreview;
    private Integer goldRowCount;
    private Integer predRowCount;
    /** 이 턴이 비교한 열 — 옛 run 의 저장분에는 없다. */
    private List<ComparedColumn> comparedColumns;

    /**
     * 화면의 턴 배지가 그대로 그린다 — 케이스 결과와 같은 규칙으로 가르고, 화면은 다시 가르지 않는다. 읽기 전용이라
     * 역직렬화는 무시한다(저장분에 남은 값이 아니라 늘 축에서 다시 낸다).
     */
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    public Bucket getBucket() {
        return Bucket.of(overallPassed, resultVerdict, timePassed, trajectoryPassed);
    }
}
