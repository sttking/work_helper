package com.daquv.quvi.service.workspace;

/**
 * 토큰 수 ↔ 글자 수 환산 — 읽는 도구가 한 번에 돌려줄 양을 글자로 자를 때 쓴다. 비율은 호출 자리가 정한 고정값이다.
 *
 * <p>함정: {@link #DOCUMENT_FALLBACK_CHARS_PER_TOKEN}=3 은 영문(글자 약 4개당 1토큰)에서만 과대추정이다. 한글은 글자 1~2개가
 * 1토큰이라 이 식은 토큰을 절반 가까이 적게 센다.
 */
public final class TokenEstimator {

    /** 문서 산문·파일 본문 자리의 환산. */
    public static final double DOCUMENT_FALLBACK_CHARS_PER_TOKEN = 3;

    private final double charsPerToken;

    private TokenEstimator(double charsPerToken) {
        this.charsPerToken = charsPerToken;
    }

    public static TokenEstimator fixed(double charsPerToken) {
        return new TokenEstimator(charsPerToken);
    }

    public double charsPerToken() {
        return charsPerToken;
    }

    /** 토큰 한도를 글자 한도로 — 내림. */
    public int tokensToChars(int tokens) {
        if (tokens <= 0) return 0;
        return (int) Math.min(Integer.MAX_VALUE, (long) (tokens * charsPerToken));
    }
}
