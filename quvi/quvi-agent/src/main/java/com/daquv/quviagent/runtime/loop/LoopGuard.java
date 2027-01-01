package com.daquv.quviagent.runtime.loop;

/**
 * 루프가 헛돌거나 상한에 닿을 때의 선택지 — quvi-data 의 node override 와 같은 칸, 같은 기본값. 상한에서의 마지막 답만 기본 켬이고
 * 나머지는 기본 끔이다.
 *
 * <p>경고는 tool 결과에 글을 이을 뿐 막거나 멈추지 않는다 — 멈추는 것은 상한(반복 상한·같은 호출 반복 상한·도구 호출 상한)뿐이다.
 * 횟수 칸은 2 미만이면 끈 것이다.
 *
 * @param noProgressWarnAfter    같은 tool 이 인자와 상관없이 같은 꼴의 결과를 잇달아 이만큼 돌려주면 경고한다
 * @param sameToolWarnAfter      한 loop 진입에서 같은 tool 을 이만큼 부를 때마다 경고한다 — 결과가 매번 달라도 센다
 * @param finalOnLimit           같은 호출 반복 상한·반복 상한·도구 호출 상한에 닿았을 때 끝내기 전에 마지막 답을 한 번 강제한다
 */
public record LoopGuard(int noProgressWarnAfter, int sameToolWarnAfter, boolean finalOnLimit) {

    /** quvi-data 의 제품 기본값 — 빈 node override 와 같다. */
    public static final LoopGuard DEFAULT = new LoopGuard(0, 0, true);

    /** 모든 선택지를 끈 값 — 제품 기본값이 아니다. */
    public static final LoopGuard OFF = new LoopGuard(0, 0, false);

    public LoopGuard {
        noProgressWarnAfter = noProgressWarnAfter >= 2 ? noProgressWarnAfter : 0;
        sameToolWarnAfter = sameToolWarnAfter >= 2 ? sameToolWarnAfter : 0;
    }
}
