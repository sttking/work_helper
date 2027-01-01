package com.daquv.quvi.service.sl.similarity;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — `RomanizationStrategy` 의 한국어 → 로마자 변환 contract + 유사도:
 *          (1) 특정 발음 매핑 (삼성→samseong, 국민→gukmin, 가람→garam, 신한→sinhan)
 *              — 국립국어원 로마자 표기법 준수 (변경 시 외국 vendor 입력 매칭 깨짐),
 *          (2) 영문 mixed 입력 유지 (KB → kb 소문자),
 *          (3) 빈/null 입력 → empty,
 *          (4) 상대 순서 — `samsung` vs `삼성` > `samsung` vs `가람` (영문↔한글 vendor 명
 *              매칭의 domain 신호. 외국 query 가 한국 컬럼 매칭하는 데 사용).
 *          (CLAUDE.md `Testing > Test purpose`)
 */
public class RomanizationStrategyTest {

    private final RomanizationStrategy strategy = new RomanizationStrategy();

    // --- 로마자 변환 테스트 ---

    @Test
    public void romanize_Samsung() {
        assertThat(strategy.romanize("삼성")).isEqualTo("samseong");
    }

    @Test
    public void romanize_Kookmin() {
        assertThat(strategy.romanize("국민")).isEqualTo("gukmin");
    }

    @Test
    public void romanize_Garam() {
        assertThat(strategy.romanize("가람")).isEqualTo("garam");
    }

    @Test
    public void romanize_Shinhan() {
        assertThat(strategy.romanize("신한")).isEqualTo("sinhan");
    }

    @Test
    public void romanize_MixedKoreanEnglish() {
        // 비한글은 lowercase로 유지
        assertThat(strategy.romanize("KB국민카드")).isEqualTo("kbgukminkadeu");
    }

    @Test
    public void romanize_EmptyAndNull() {
        assertThat(strategy.romanize("")).isEmpty();
        assertThat(strategy.romanize(null)).isEmpty();
    }

    // --- 유사도 계산 테스트 (상대 순서 검증) ---

    @Test
    public void calculate_SamsungRanksHigherThanUnrelated() {
        // "samsung" vs "삼성" → "samsung" vs "samseong" (로마자 유사)
        // "samsung" vs "가람" → "samsung" vs "garam" (무관)
        double samsungScore = strategy.calculate("samsung", "삼성");
        double garamScore = strategy.calculate("samsung", "가람");

        assertThat(samsungScore).isGreaterThan(garamScore);
    }

    @Test
    public void calculate_SamsungHwajaeRanksHigherThanUnrelated() {
        // "samsung" vs "삼성화재" → "samsung" vs "samseonghwajae"
        // "samsung" vs "신한은행" → "samsung" vs "sinhan-eunhaeng"
        double hwajaeScore = strategy.calculate("samsung", "삼성화재");
        double shinhanScore = strategy.calculate("samsung", "신한은행");

        assertThat(hwajaeScore).isGreaterThan(shinhanScore);
    }
}
