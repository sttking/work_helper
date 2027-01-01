package com.daquv.quvi.dto.eval;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * eval 멀티턴 케이스의 후속 턴 한 개.
 *
 * <p>EvalCase 의 turn-0(기존 {@code inputQuestion}/{@code goldSql}) 뒤에 이어지는 후속 질문 + 그
 * 질문의 gold SQL. 케이스별 후속 턴 리스트는 {@code quvi_text_store}(EVAL_CASE, field_name=
 * "followUpTurns")에 JSON 배열로 분할 저장된다 — 별도 테이블 없음(무마이그레이션). 리스트가
 * 비어있으면 그 케이스는 단일 턴(오늘과 동일 동작).</p>
 */
// 저장된 followUpTurns JSON 에는 이 class 에 없는 키가 남아 있다 — 모르는 키에 터지면 그 케이스가 조용히 단일 턴이 된다.
@JsonIgnoreProperties(ignoreUnknown = true)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class FollowUpTurn {
    /** 후속 질문. 직전 턴의 결과/대화를 참조하는 자연어 질문. */
    private String question;
    /**
     * 이 후속 질문의 gold SQL. 맥락 없이 단독 실행되어 기대 result-set 을 낸다(비교 baseline).
     * outcomeType 이 PRODUCES_SQL(기본)일 때만 필요 — ASKS_CLARIFICATION 기대 턴은 null 허용.
     */
    private String goldSql;
    /**
     * 이 턴의 gold 가 실행될 소스(binding). null 이면 turn-0 의 좌표를 잇는다 — 저작 화면은 케이스
     * 단위로만 지목받으므로 이 값을 정하는 것은 API·import 뿐이고, 화면은 받은 값을 되돌려 보낼 뿐이다.
     */
    private Long goldSourceId;
    /**
     * 이 발화의 기대 trajectory 종류 (Outcome-type 축). null=미선언=PRODUCES_SQL(하위호환 —
     * outcomeType 없이 저장된 기존 케이스는 SQL 기대로 해석). ERROR 는 실제 전용이라 여기 올 수 없다.
     */
    private OutcomeType outcomeType;
    /**
     * 이 발화의 기대 Trajectory·Prohibited Call (Trajectory 축의 선언 부분). null/빈 선언 = 호출 횟수 한도만 걸린다.
     * 기대 종류를 가리지 않는다 — gold 가 없는 종류는 오히려 Trajectory 말고 검증할 것이 없다.
     */
    private TrajectoryExpectation trajectory;

    /** SQL 기대 턴(outcomeType=null=PRODUCES_SQL) 편의 생성자 — question + goldSql. */
    public FollowUpTurn(String question, String goldSql) {
        this.question = question;
        this.goldSql = goldSql;
    }

    /** 기대 종류 선언 턴 편의 생성자. */
    public FollowUpTurn(String question, String goldSql, OutcomeType outcomeType) {
        this.question = question;
        this.goldSql = goldSql;
        this.outcomeType = outcomeType;
    }

    public OutcomeType effectiveOutcomeType() {
        return OutcomeType.effective(outcomeType);
    }

    public boolean requiresGold() {
        return effectiveOutcomeType().requiresGold();
    }
}
