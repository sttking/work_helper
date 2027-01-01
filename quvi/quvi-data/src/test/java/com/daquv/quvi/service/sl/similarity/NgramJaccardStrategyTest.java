package com.daquv.quvi.service.sl.similarity;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Purpose: property — `NgramJaccardStrategy` 알고리즘 contract:
 *          (1) 동일 → 1.0, (2) 부분 overlap → (0, 1), (3) 무관 → < 0.3,
 *          (4) n=3 trigram 변형도 동일 contract,
 *          (5) 빈/null 입력 → 0.0.
 *          한국어 컬럼명 / domain 어휘 retrieval 의 surface-form 유사도 신호.
 *          (CLAUDE.md `Testing > Test purpose`)
 */
public class NgramJaccardStrategyTest {

    private final NgramJaccardStrategy strategy = new NgramJaccardStrategy();

    @Test
    @DisplayName("동일 문자열은 1.0")
    public void identicalTextScoresOne() {
        assertThat(strategy.calculate("외화송금", "외화송금")).isEqualTo(1.0);
    }

    @Test
    @DisplayName("부분 매칭은 0.0~1.0 사이")
    public void partialOverlapScoresBetween() {
        double s = strategy.calculate("외화송금", "외화송금수수료");
        assertThat(s).isBetween(0.0, 1.0).isGreaterThan(0.0);
    }

    @Test
    @DisplayName("완전 무관한 문자열은 낮은 점수")
    public void unrelatedTextScoresLow() {
        double s = strategy.calculate("외화송금", "고객정보");
        assertThat(s).isLessThan(0.3);
    }

    @Test
    @DisplayName("빈 입력은 0.0")
    public void emptyInputScoresZero() {
        assertThat(strategy.calculate("", "x")).isEqualTo(0.0);
        assertThat(strategy.calculate("x", null)).isEqualTo(0.0);
    }

    @Test
    @DisplayName("n=3 trigram도 동작")
    public void trigramStrategyWorks() {
        NgramJaccardStrategy trigram = new NgramJaccardStrategy(3);
        assertThat(trigram.calculate("abcdef", "abcdef")).isEqualTo(1.0);
        assertThat(trigram.calculate("abcdef", "abcxyz")).isBetween(0.0, 1.0);
    }
}
