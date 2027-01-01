package com.daquv.quvi.dto.eval;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.List;

/**
 * Expected Call의 인자에 거는 조건 하나 — <b>결정적</b> 문자열 게이트.
 *
 * <p>동의 집합({@code aliases}) + 극성이며, 판정은 호출 인자 JSON 원문에 대한 포함 검사다.
 * alias 를 단일 문자열이 아니라 집합으로 두는 것은 모델이 같은 의도를 매번 다른 문자열로 쓰지만
 * 어휘는 몇 개로 수렴하기 때문이다 — 동의 집합이 임베딩 없이 표현 변동을 흡수한다.</p>
 *
 * <p><b>술어가 이 둘뿐인 것은 의도다.</b> 어휘는 실행된 Trajectory의 실제 분포를 보고 늘린다 — 실물 없이
 * 늘리면 아무도 안 쓰는 술어가 남고 정작 필요한 것이 빠진다. 늘릴 자리는
 * {@link com.daquv.quvi.service.eval.TrajectoryEvaluator} 의 인자 판정 한 곳이다.</p>
 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class ArgumentExpectation {

    /** 동의 집합. blank 아닌 값이 하나도 없으면 판정에서 스킵된다(저작 검증이 먼저 거부한다). */
    private List<String> aliases;

    /** null 은 malformed — 판정에서 스킵. */
    private Polarity polarity;

    public enum Polarity {
        /** aliases 중 하나 이상이 인자에 나타나야 한다. */
        MUST_CONTAIN,
        /** aliases 중 어느 것도 인자에 나타나면 안 된다. */
        MUST_NOT_CONTAIN
    }
}
