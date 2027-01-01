package com.daquv.quvi.dto.eval;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.List;

/**
 * Expected Call 하나 — (도구, 인자 기대).
 *
 * <p>도구 이름은 대조 시점에 canonical key 로 접히므로 운영자가 어떤 표기로 적었는지는 판정에
 * 영향을 주지 않는다.</p>
 *
 * <p>인자 기대가 비면 <b>도구만</b> 본다 — "이 도구를 부르기는 했는가". 여럿이면 AND 다.
 * 오늘 인자 판정은 전부 술어이며, 인자가 업무 데이터를 겨눈 실행 가능 SQL 인 경우의 실행 기반
 * 판정(결과집합 동치)은 아직 이 표현에 흡수되지 않았다 — 흡수되면 gold SQL 이 호출 하나짜리 기대
 * Trajectory의 인자 기대가 되며, 그 분기가 붙을 자리는
 * {@link com.daquv.quvi.service.eval.TrajectoryEvaluator} 의 인자 판정 한 곳이다.</p>
 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class ExpectedCall {

    /** 도구 이름. blank 면 판정에서 스킵된다(저작 검증이 먼저 거부한다). */
    private String tool;

    /** 이 호출의 인자가 만족해야 할 조건들(AND). null/빈 리스트 = 인자 무관. */
    private List<ArgumentExpectation> arguments;

    public ExpectedCall(String tool) {
        this.tool = tool;
    }
}
