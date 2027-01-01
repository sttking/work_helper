package com.daquv.quvi.service.workspace;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;


/**
 * 읽는 도구가 한 번에 돌려줄 양의 바탕이 되는 창(토큰) — 배포가 정한 하나의 값이다. 모델을 부르지 않으므로 모델의 창을 묻지 않는다.
 *
 * <p>작게 잡아야 안전하다 — 실제 창이 더 크면 나눠 읽는 왕복이 늘 뿐이지만, 더 작으면 읽은 것이 대화에 들지 않는다. 값은 출시되는
 * 모델들의 창을 따라 주기적으로 올린다(2024 에는 8,192, 2026-10 에는 경량 로컬 모델도 64K 라 65,536).
 */
@Component
public class ReadBudgets {

    public static final int DEFAULT_WINDOW_TOKENS = 65536;

    private final int windowTokens;

    public ReadBudgets() {
        this(DEFAULT_WINDOW_TOKENS);
    }

    @Autowired
    public ReadBudgets(@Value("${quvi.read.window-tokens}") int windowTokens) {
        this.windowTokens = windowTokens;
    }

    public int windowTokens() {
        return windowTokens;
    }

    public ReadBudget readBudget(double windowFraction) {
        return new ReadBudget(ReadBudget.tokens(windowTokens, windowFraction),
                TokenEstimator.fixed(TokenEstimator.DOCUMENT_FALLBACK_CHARS_PER_TOKEN));
    }
}
