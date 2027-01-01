package com.daquv.quviagent.llm.common;

import java.util.OptionalDouble;

import com.daquv.quviagent.llm.LlmClient;
import com.daquv.quviagent.llm.config.LlmConfig;

/**
 * 글자 수 ↔ 토큰 수 환산 — LLM 을 부르기 전에 크기를 재야 해서 실측이 없는 자리가 쓴다.
 *
 * <p>비율은 그 모델에서 배운 값({@link ModelTokenCalibration#charsPerToken})이 우선이고, 아직 표본이 없으면 호출 자리가 넘긴
 * fallback 이다. fallback 은 자리마다 다르다 — 각각 그 자리의 내용(문서 산문·HTML·숫자 JSON)으로 잡은 값이라
 * 하나로 합치지 않는다. 결과는 늘 {@code ContextWindowResolver} 가 준 토큰 창과 비교한다.
 *
 * <p>함정: {@link #DOCUMENT_FALLBACK_CHARS_PER_TOKEN}=3 은 영문(글자 약 4개당 1토큰)에서만 과대추정이다. 한글은
 * 글자 1~2개가 1토큰이라 이 식은 토큰을 절반 가까이 적게 센다 — 관측값이 들어오기 전까지 게이트가 한글 문서를
 * 실제보다 작게 본다.
 */
public final class TokenEstimator {

    /** 문서 산문·파일 본문 자리의 fallback. */
    public static final double DOCUMENT_FALLBACK_CHARS_PER_TOKEN = 3;

    private final double charsPerToken;
    private final boolean measured;

    private TokenEstimator(double charsPerToken, boolean measured) {
        this.charsPerToken = charsPerToken;
        this.measured = measured;
    }

    /** 그 모델의 관측 비율, 없으면 fallback. {@code config} 는 null 허용(그때는 fallback). */
    public static TokenEstimator forConfig(LlmConfig config, double fallbackCharsPerToken) {
        OptionalDouble observed = ModelTokenCalibration.shared().charsPerToken(config);
        return observed.isPresent()
                ? new TokenEstimator(observed.getAsDouble(), true)
                : new TokenEstimator(fallbackCharsPerToken, false);
    }

    /** {@code llmClient} 와 그 설정은 null 허용(설정 미완) → fallback. */
    public static TokenEstimator forClient(LlmClient llmClient, double fallbackCharsPerToken) {
        return forConfig(llmClient == null ? null : llmClient.getLlmConfig(), fallbackCharsPerToken);
    }

    public static TokenEstimator fixed(double charsPerToken) {
        return new TokenEstimator(charsPerToken, false);
    }

    public double charsPerToken() {
        return charsPerToken;
    }

    /** 관측값이면 true, fallback 이면 false — 로그·기록에서 어림의 출처를 밝힐 때 쓴다. */
    public boolean measured() {
        return measured;
    }

    /** null/빈 문자열은 0. 올림 — 어림이 모자라는 쪽보다 넘치는 쪽이 안전하다. */
    public int estimate(String text) {
        if (text == null || text.isEmpty()) return 0;
        return estimateFromChars(text.length());
    }

    public int estimateFromChars(int chars) {
        if (chars <= 0) return 0;
        return (int) Math.min(Integer.MAX_VALUE, (long) Math.ceil(chars / charsPerToken));
    }

    /** 토큰 한도를 글자 한도로 (분할기 내부의 글자 단위 절단에 사용). 내림. */
    public int tokensToChars(int tokens) {
        if (tokens <= 0) return 0;
        return (int) Math.min(Integer.MAX_VALUE, (long) (tokens * charsPerToken));
    }
}
