package com.daquv.quvi.service.sl.similarity;

/**
 * 유사도 계산 전략.
 *
 * <p><b>모든 계산은 {@code 0.0 ~ 1.0} 을 돌려준다</b> — 호출부가 가중합으로 섞으므로 이 범위를
 * 벗어나면 다른 전략의 기여가 조용히 왜곡된다.
 */
public interface SimilarityStrategy {

    double calculate(String text1, String text2);

    /**
     * {@code calculate(input.text(), candidate.text())} 와 같은 점수를 돌려준다. default 구현은 변환 결과를
     * 무시하므로 사전 계산은 선택적 최적화다.
     */
    default double calculateWithPrecomputed(PrecomputedText input, PrecomputedText candidate) {
        return calculate(input.text(), candidate.text());
    }

    /** ⛔ 로깅·디버깅 표시용 — 이 값으로 분기하지 말 것. */
    String name();
}
