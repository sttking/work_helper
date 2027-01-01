package com.daquv.quvi.service.sl.similarity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Purpose: property — `TokenSetJaccardStrategy` 의 token-set Jaccard contract:
 *          (1) **순서 무관** (외화 송금 == 송금 외화 → 1.0) — LCS 와 차별화되는 본 strategy 의 핵심,
 *          (2) |A∩B| / |A∪B| 정량 공식 (2/3 등),
 *          (3) 무관 토큰 → 0.0,
 *          (4) 구두점/공백 → token boundary (외화-송금/수수료 ≡ 외화,송금,수수료),
 *          (5) 빈/null → 0.0.
 *          어순 무관 set-overlap 신호 — LCS (어순 보존) 와 함께 multi-strategy retrieval
 *          점수 결합의 직교 신호.
 *          (CLAUDE.md `Testing > Test purpose`)
 */
public class TokenSetJaccardStrategyTest {

    private final TokenSetJaccardStrategy strategy = new TokenSetJaccardStrategy();

    @Test
    @DisplayName("동일 토큰 집합은 1.0")
    public void identicalTokenSetScoresOne() {
        assertThat(strategy.calculate("외화 송금", "송금 외화")).isEqualTo(1.0);
    }

    @Test
    @DisplayName("토큰 부분 겹침")
    public void partialTokenOverlap() {
        // {외화, 송금, 수수료} ∩ {외화, 송금} = 2, ∪ = 3 → 2/3
        double s = strategy.calculate("외화 송금 수수료", "외화 송금");
        assertThat(s).isEqualTo(2.0 / 3.0, within(1e-9));
    }

    @Test
    @DisplayName("완전 무관한 토큰은 0.0")
    public void disjointTokensScoreZero() {
        assertThat(strategy.calculate("외화 송금", "주식 거래")).isEqualTo(0.0);
    }

    @Test
    @DisplayName("빈 입력은 0.0")
    public void emptyInputScoresZero() {
        assertThat(strategy.calculate("", "x")).isEqualTo(0.0);
        assertThat(strategy.calculate(null, "x")).isEqualTo(0.0);
    }

    @Test
    @DisplayName("구두점/공백 무시")
    public void punctuationIsTokenBoundary() {
        // "외화-송금/수수료" 와 "외화,송금" 의 토큰 집합 같음
        double s = strategy.calculate("외화-송금/수수료", "외화,송금,수수료");
        assertThat(s).isEqualTo(1.0);
    }
}
