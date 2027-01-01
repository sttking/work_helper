package com.daquv.quvi.service.sl.similarity;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import java.util.ArrayList;
import com.daquv.quvi.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — `TokenMatchStrategy` 의 토크나이저 + 토큰 기반 유사도 contract:
 *          (1) **script boundary 분할** (한/영/숫자 경계로 token 분리, KB국민카드 →
 *              ["kb", "국민카드"]) — vendor 식별자 매칭의 기본 단위,
 *          (2) lowercase 정규화 (대소문자 무관 매칭),
 *          (3) 빈/null/공백 입력 → empty list,
 *          (4) 유사도는 token overlap 기반 (구체 정량 invariant 는 추가 테스트).
 *          한국어/영문 혼합 컬럼명 (예: "KB국민카드") 의 surface-form retrieval 의 표준
 *          tokenizer — 변경 시 retrieval recall 회귀.
 *          (CLAUDE.md `Testing > Test purpose`)
 */
public class TokenMatchStrategyTest {

    private final TokenMatchStrategy strategy = new TokenMatchStrategy();

    // --- 토크나이저 테스트 ---

    @Test
    public void tokenize_KoreanEnglishMixed_SplitsByScriptBoundary() {
        List<String> tokens = strategy.tokenize("KB국민카드");
        assertThat(tokens).containsExactly("kb", "국민카드");
    }

    @Test
    public void tokenize_KoreanEnglishWithSpaces_SplitsBySpaceAndScript() {
        List<String> tokens = strategy.tokenize("AB 가람 카드");
        assertThat(tokens).containsExactly("ab", "가람", "카드");
    }

    @Test
    public void tokenize_NumbersAndLettersAndKorean_SplitsAll() {
        List<String> tokens = strategy.tokenize("123ABC한글");
        assertThat(tokens).containsExactly("123", "abc", "한글");
    }

    @Test
    public void tokenize_LowercaseNormalization() {
        List<String> tokens = strategy.tokenize("KB카드");
        assertThat(tokens).containsExactly("kb", "카드");
    }

    @Test
    public void tokenize_EmptyAndNull_ReturnsEmptyList() {
        assertThat(strategy.tokenize("")).isEmpty();
        assertThat(strategy.tokenize(null)).isEmpty();
        assertThat(strategy.tokenize("   ")).isEmpty();
    }

    // --- 유사도 계산 테스트 ---

    @Test
    public void calculate_AllTokensMatch_ReturnsOne() {
        // "kb카드" tokens: ["kb", "카드"]
        // "KB국민카드" tokens: ["kb", "국민카드"]
        // "kb" equals match, "카드" substring match in "국민카드"
        double score = strategy.calculate("kb카드", "KB국민카드");
        assertThat(score).isEqualTo(1.0);
    }

    @Test
    public void calculate_PartialTokenMatch_ReturnsRatio() {
        // "kb은행" tokens: ["kb", "은행"]
        // "KB국민카드" tokens: ["kb", "국민카드"]
        // "kb" matches, "은행" does not → 1/2 = 0.5
        double score = strategy.calculate("kb은행", "KB국민카드");
        assertThat(score).isEqualTo(0.5);
    }

    @Test
    public void calculate_NoTokenMatch_ReturnsZero() {
        // "신한은행" tokens: ["신한은행"]
        // "KB국민카드" tokens: ["kb", "국민카드"]
        double score = strategy.calculate("신한은행", "KB국민카드");
        assertThat(score).isEqualTo(0.0);
    }

    @Test
    public void calculate_EmptyInput_ReturnsZero() {
        double score = strategy.calculate("", "KB국민카드");
        assertThat(score).isEqualTo(0.0);
    }

    // --- 한글 알파벳 음역 정규화 테스트 ---

    @Test
    public void normalizeKoreanAlphabet_KbToKB() {
        assertThat(strategy.normalizeKoreanAlphabet("케이비카드")).isEqualTo("kb카드");
    }

    @Test
    public void normalizeKoreanAlphabet_Abc() {
        assertThat(strategy.normalizeKoreanAlphabet("에이비씨")).isEqualTo("abc");
    }

    @Test
    public void normalizeKoreanAlphabet_MixedWithNormalKorean() {
        // "케이비"만 변환, "국민카드"는 유지
        assertThat(strategy.normalizeKoreanAlphabet("케이비국민카드")).isEqualTo("kb국민카드");
    }

    @Test
    public void normalizeKoreanAlphabet_NoAlphabetPhonetics() {
        // 일반 한글은 변환 없음
        assertThat(strategy.normalizeKoreanAlphabet("삼성카드")).isEqualTo("삼성카드");
    }

    @Test
    public void calculate_KoreanAlphabetPhonetic_MatchesEnglish() {
        // "케이비카드" → normalize → "kb카드" → tokens: ["kb", "카드"]
        // "KB국민카드" → tokens: ["kb", "국민카드"]
        // "kb" matches, "카드" substring in "국민카드" → 2/2 = 1.0
        double score = strategy.calculate("케이비카드", "KB국민카드");
        assertThat(score).isEqualTo(1.0);
    }

    // --- 외래어 loan word 정규화 테스트 ---

    @Test
    public void normalizeKoreanLoanWords_BankToEnglish() {
        assertThat(strategy.normalizeKoreanLoanWords("카카오뱅크")).isEqualTo("카카오bank");
    }

    @Test
    public void normalizeKoreanLoanWords_InsuranceToEnglish() {
        assertThat(strategy.normalizeKoreanLoanWords("인슈어런스")).isEqualTo("insurance");
    }

    @Test
    public void normalizeKoreanLoanWords_NoLoanWord() {
        assertThat(strategy.normalizeKoreanLoanWords("삼성카드")).isEqualTo("삼성카드");
    }

    @Test
    public void normalizeKoreanLoanWords_NullAndEmpty() {
        assertThat(strategy.normalizeKoreanLoanWords(null)).isNull();
        assertThat(strategy.normalizeKoreanLoanWords("")).isEmpty();
    }

    // --- 동의어 매칭 테스트 ---

    @Test
    public void calculate_EnglishBankMatchesKoreanBank() {
        // "하나bank" → tokens: ["하나", "bank"]
        // "하나은행" → tokens: ["하나은행"]
        // "하나" substring match, "bank" → synonym "은행" → substring match → 2/2 = 1.0
        double score = strategy.calculate("하나bank", "하나은행");
        assertThat(score).isEqualTo(1.0);
    }

    @Test
    public void calculate_KoreanBank_SynonymMatchesBank() {
        // "은행" → tokens: ["은행"]
        // "국민bank" → candidateTokens: ["국민", "bank"]
        // "은행" not in candidateTokens, not substring, synonym "bank" in candidateTokens → match
        double score = strategy.calculate("은행", "국민bank");
        assertThat(score).isEqualTo(1.0);
    }

    @Test
    public void calculate_LoanWordBank_FullPipeline() {
        // "신한뱅크" → loanWord → "신한bank" → tokens: ["신한", "bank"]
        // "신한은행" → tokens: ["신한은행"]
        // "신한" substring ✓, "bank" synonym "은행" substring ✓ → 2/2 = 1.0
        double score = strategy.calculate("신한뱅크", "신한은행");
        assertThat(score).isEqualTo(1.0);
    }

    @Test
    public void calculate_SynonymSecurities_MatchesSecurities() {
        // "securities" → tokens: ["securities"]
        // "한국증권" → tokens: ["한국증권"]
        // "securities" synonym "증권" → substring in "한국증권" → 1/1 = 1.0
        double score = strategy.calculate("securities", "한국증권");
        assertThat(score).isEqualTo(1.0);
    }

    @Test
    public void calculate_SynonymInvestment_MatchesInvestment() {
        double score = strategy.calculate("investment", "한국투자증권");
        assertThat(score).isEqualTo(1.0);
    }

    @Test
    void aMissingDictionaryResourceFailsWithItsPathNotAnUnexplainedNullPointer() {
        assertThatThrownBy(() -> TokenMatchStrategy.loadCsv("similarity/no-such-dictionary.csv", (a, b) -> { }))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("similarity/no-such-dictionary.csv");
    }

    @Test
    void theShippedDictionariesParseIntoPairs() {
        List<String> pairs = new ArrayList<>();

        TokenMatchStrategy.loadCsv("similarity/word-synonym.csv", (eng, kor) -> pairs.add(eng + "," + kor));

        assertThat(pairs).isNotEmpty().allSatisfy(p -> assertThat(p).doesNotStartWith(",").doesNotEndWith(","));
    }
}
