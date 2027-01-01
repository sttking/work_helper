package com.daquv.quvi.service.workspace;


/**
 * 읽는 도구 호출 한 번이 돌려줄 수 있는 양 — 그 node 모델 창의 비율({@link ReadBudgets#readBudget}).
 * 파일·문서·보고서 파일을 읽는 도구가 모두 이것 하나로 잰다.
 *
 * <p>행 수·글자 수 같은 고정 숫자로 묶지 않는다 — 같은 50행이 수백 자일 수도 수만 자일 수도 있고, 막으려는 것은
 * 대화에 실리는 양이다. 창이 넉넉한 모델은 한 번에 통째로 읽고(나눠 읽으면 왕복이 하나씩 는다), 작은 창만
 * 예산에 걸려 다음 위치부터 이어 읽는다. 걸려도 닿지 못하는 곳이 남으면 안 된다 — 이어 읽을 위치를 함께 준다.
 */
public record ReadBudget(int tokens, TokenEstimator estimator) {

    /** 창 비율이 이보다 작게 나오면 나눠 읽기조차 어려워진다 — 작은 창·오설정의 바닥. */
    public static final int MIN_TOKENS = 1024;

    public static int tokens(int windowTokens, double windowFraction) {
        long budget = (long) (windowTokens * windowFraction);
        return (int) Math.min(Integer.MAX_VALUE, Math.max(MIN_TOKENS, budget));
    }

    /** 글자 단위로 자르는 자리가 쓰는 환산. */
    public int chars() {
        return estimator.tokensToChars(tokens);
    }
}
