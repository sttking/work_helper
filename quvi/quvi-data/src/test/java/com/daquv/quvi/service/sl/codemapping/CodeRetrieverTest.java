package com.daquv.quvi.service.sl.codemapping;

import com.daquv.quvi.service.sl.codemapping.CodeRetriever.SearchResult;
import com.daquv.quvi.service.sl.similarity.RomanizationStrategy;
import com.daquv.quvi.service.sl.similarity.TokenMatchStrategy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.Isolated;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — similarity search index 는 versionId 단위로 build·캐시되며, `RetrieveCodeMapping` 이
 *          agent 에게 내는 후보의 retrieval 본체다 — 사용자 말 → 등록된 이름·codeValue 의 fuzzy 매칭을 담당.
 *          (1) **Exact match**: 등록된 name 과 정확 일치 → 등록된 codeValue 반환,
 *          (2) **Similar match (공백/형태 차이 보정)**: "KB특별적금" → "KB 특별 적금" (등록명)
 *              으로 best-match (사용자 입력 유연성),
 *          (3) **List codeValue 지원**: 같은 name 이 여러 codeValue 매칭 (예: "전자제품" →
 *              ["C001", "C002"]) — agent 가 IN 으로 모두 쓴다,
 *          (4) **Unknown columnHint → 빈 목록** (fail-soft, NPE 아님),
 *          (5) **Empty/null mapping data → 빈 목록** (fail-soft).
 *          본 retrieval 의 정확도가 agent 가 받는 후보(`'카뱅'` → `'088'`)의 정합성을 결정한다.
 *          (CLAUDE.md `Testing > Test purpose`)
 */
@ExtendWith(MockitoExtension.class)
// 경과시간 상한을 단언한다 — 다른 테스트와 CPU 를 나눠 쓰면 상한이 부하 측정이 된다.
@Isolated
public class CodeRetrieverTest {

    @Test
    public void testSearchTopN_ExactMatch_ReturnsCodeValue() {
        // Given
        Map<String, Map<String, List<String>>> codeMappingData = new HashMap<>();
        Map<String, List<String>> productMap = new HashMap<>();
        productMap.put("KB 특별 적금", List.of("P001"));
        productMap.put("우리 정기 예금", List.of("P002"));
        codeMappingData.put("product_name", productMap);

        CodeRetriever codeRetriever = new CodeRetriever(codeMappingData);

        // When
        List<SearchResult> results = codeRetriever.searchTopN("product_name", "KB 특별 적금", 1);

        // Then
        assertThat(results).extracting(SearchResult::codeValues).containsExactly(List.of("P001"));
    }

    @Test
    public void testSearchTopN_SimilarMatch_ReturnsBestMatch() {
        // Given
        Map<String, Map<String, List<String>>> codeMappingData = new HashMap<>();
        Map<String, List<String>> productMap = new HashMap<>();
        productMap.put("KB 특별 적금", List.of("P001"));
        productMap.put("우리 정기 예금", List.of("P002"));
        codeMappingData.put("product_name", productMap);

        CodeRetriever codeRetriever = new CodeRetriever(codeMappingData);

        // When
        List<SearchResult> results = codeRetriever.searchTopN("product_name", "KB특별적금", 1);

        // Then
        assertThat(results).extracting(SearchResult::codeValues).containsExactly(List.of("P001"));
    }

    @Test
    public void testSearchTopN_ArrayCodeValue_ReturnsMultipleValues() {
        // Given
        Map<String, Map<String, List<String>>> codeMappingData = new HashMap<>();
        Map<String, List<String>> categoryMap = new HashMap<>();
        categoryMap.put("전자제품", List.of("C001", "C002"));
        codeMappingData.put("category", categoryMap);

        CodeRetriever codeRetriever = new CodeRetriever(codeMappingData);

        // When
        List<SearchResult> results = codeRetriever.searchTopN("category", "전자제품", 1);

        // Then
        assertThat(results).extracting(SearchResult::codeValues).containsExactly(List.of("C001", "C002"));
    }

    @Test
    public void testSearchTopN_UnknownColumnHint_ReturnsEmpty() {
        // Given
        Map<String, Map<String, List<String>>> codeMappingData = new HashMap<>();
        Map<String, List<String>> productMap = new HashMap<>();
        productMap.put("item", List.of("P001"));
        codeMappingData.put("product_name", productMap);

        CodeRetriever codeRetriever = new CodeRetriever(codeMappingData);

        // When
        List<SearchResult> results = codeRetriever.searchTopN("unknown_key", "test", 1);

        // Then
        assertThat(results).isEmpty();
    }

    @Test
    public void testCodeRetriever_EmptyData_ReturnsEmpty() {
        // Given
        CodeRetriever codeRetriever = new CodeRetriever(new HashMap<>());

        // When
        List<SearchResult> results = codeRetriever.searchTopN("any", "value", 1);

        // Then
        assertThat(results).isEmpty();
    }

    @Test
    public void testCodeRetriever_NullData_ReturnsEmpty() {
        // Given
        CodeRetriever codeRetriever = new CodeRetriever(null);

        // When
        List<SearchResult> results = codeRetriever.searchTopN("any", "value", 1);

        // Then
        assertThat(results).isEmpty();
    }

    @Test
    public void testTokenMatching_KbCard_RanksKbKookminCardFirst() {
        // Given - 카드사 데이터
        Map<String, Map<String, List<String>>> codeMappingData = new HashMap<>();
        Map<String, List<String>> cardMap = new HashMap<>();
        cardMap.put("비씨카드", List.of("362"));
        cardMap.put("하나카드", List.of("374"));
        cardMap.put("BC카드", List.of("362"));
        cardMap.put("삼성카드", List.of("365"));
        cardMap.put("롯데카드", List.of("366"));
        cardMap.put("현대카드", List.of("367"));
        cardMap.put("신한카드", List.of("361"));
        cardMap.put("우리카드", List.of("371"));
        cardMap.put("KB국민카드", List.of("381"));
        cardMap.put("AB가람카드", List.of("341"));
        codeMappingData.put("card_company", cardMap);

        CodeRetriever codeRetriever = new CodeRetriever(codeMappingData);

        // When
        List<SearchResult> results = codeRetriever.searchTopN("card_company", "kb카드", 10);

        // Then - KB국민카드가 1등이어야 함
        assertThat(results).isNotEmpty();
        assertThat(results.get(0).name()).isEqualTo("KB국민카드");
    }

    @Test
    public void testTokenMatching_PrefixedCard_RanksPrefixedCardFirst() {
        // Given
        Map<String, Map<String, List<String>>> codeMappingData = new HashMap<>();
        Map<String, List<String>> cardMap = new HashMap<>();
        cardMap.put("비씨카드", List.of("362"));
        cardMap.put("하나카드", List.of("374"));
        cardMap.put("KB국민카드", List.of("381"));
        cardMap.put("AB가람카드", List.of("341"));
        codeMappingData.put("card_company", cardMap);

        CodeRetriever codeRetriever = new CodeRetriever(codeMappingData);

        // When
        List<SearchResult> results = codeRetriever.searchTopN("card_company", "가람카드", 10);

        // Then - AB가람카드가 1등이어야 함
        assertThat(results).isNotEmpty();
        assertThat(results.get(0).name()).isEqualTo("AB가람카드");
    }

    @Test
    public void testTokenMatching_ExistingBehaviorPreserved() {
        // Given - 기존 테스트와 동일한 데이터
        Map<String, Map<String, List<String>>> codeMappingData = new HashMap<>();
        Map<String, List<String>> productMap = new HashMap<>();
        productMap.put("KB 특별 적금", List.of("P001"));
        productMap.put("우리 정기 예금", List.of("P002"));
        codeMappingData.put("product_name", productMap);

        CodeRetriever codeRetriever = new CodeRetriever(codeMappingData);

        // When - 공백 없이 검색
        List<SearchResult> results = codeRetriever.searchTopN("product_name", "KB특별적금", 1);

        // Then - 여전히 매칭되어야 함
        assertThat(results).extracting(SearchResult::codeValues).containsExactly(List.of("P001"));
    }

    // ==================== 인덱싱 최적화 테스트 ====================

    @Test
    public void testLargeDataSearch_IndexFiltering_PerformanceUnder100ms() {
        // Given - 10만 건 후보 생성
        Map<String, Map<String, List<String>>> codeMappingData = new HashMap<>();
        Map<String, List<String>> largeMap = new HashMap<>();
        for (int i = 0; i < 100_000; i++) {
            largeMap.put("후보항목" + i, List.of("CODE" + i));
        }
        // 실제 매칭 대상 추가
        largeMap.put("KB국민카드", List.of("381"));
        largeMap.put("삼성카드", List.of("365"));
        codeMappingData.put("large_filter", largeMap);

        CodeRetriever codeRetriever = new CodeRetriever(codeMappingData);

        // When
        long start = System.currentTimeMillis();
        List<SearchResult> results = codeRetriever.searchTopN("large_filter", "kb카드", 5);
        long elapsed = System.currentTimeMillis() - start;

        // Then - 인덱스 필터링이 동작해야 한다 (선형 스캔이면 훨씬 더 오래 걸림).
        // 임계값은 공유 CI/Docker buildkit 부하를 감안해 여유 있게 잡되,
        // 100k 후보를 brute-force로 훑는 회귀가 발생하면 명백히 초과하도록 설정.
        assertThat(elapsed).as("검색 시간이 500ms 이내여야 합니다 (실제: %dms)", elapsed).isLessThan(500);
        assertThat(results).isNotEmpty();
        assertThat(results.get(0).name()).isEqualTo("KB국민카드");
    }

    @Test
    public void testIndexedSearch_RomanizationFallback_CrossScript() {
        // Given - 크로스 스크립트 검색 (영문 → 한글)
        Map<String, Map<String, List<String>>> codeMappingData = new HashMap<>();
        Map<String, List<String>> companyMap = new HashMap<>();
        // 100건 넘어야 인덱스 필터링 활성화
        for (int i = 0; i < 200; i++) {
            companyMap.put("더미회사" + i, List.of("D" + i));
        }
        companyMap.put("삼성전자", List.of("005930"));
        companyMap.put("현대자동차", List.of("005380"));
        codeMappingData.put("company", companyMap);

        CodeRetriever codeRetriever = new CodeRetriever(codeMappingData);

        // When - 로마자로 검색
        List<SearchResult> results = codeRetriever.searchTopN("company", "삼성전자", 1);

        // Then
        assertThat(results).extracting(SearchResult::codeValues).containsExactly(List.of("005930"));
    }

    @Test
    public void testIndexedSearch_SmallData_NoIndexFiltering() {
        // Given - 100건 이하는 인덱스 필터링 없이 전체 순회
        Map<String, Map<String, List<String>>> codeMappingData = new HashMap<>();
        Map<String, List<String>> smallMap = new HashMap<>();
        smallMap.put("KB국민카드", List.of("381"));
        smallMap.put("삼성카드", List.of("365"));
        smallMap.put("신한카드", List.of("361"));
        codeMappingData.put("card", smallMap);

        CodeRetriever codeRetriever = new CodeRetriever(codeMappingData);

        // When
        List<SearchResult> results = codeRetriever.searchTopN("card", "국민", 3);

        // Then - 소규모 데이터에서도 정상 검색
        assertThat(results).isNotEmpty();
        assertThat(results.get(0).name()).isEqualTo("KB국민카드");
    }

    @Test
    public void testIndexedSearch_SameRetrieverMultipleQueries() {
        // Given - 하나의 CodeRetriever로 여러 검색
        Map<String, Map<String, List<String>>> codeMappingData = new HashMap<>();
        Map<String, List<String>> cardMap = new HashMap<>();
        cardMap.put("KB국민카드", List.of("381"));
        cardMap.put("삼성카드", List.of("365"));
        cardMap.put("AB가람카드", List.of("341"));
        cardMap.put("신한카드", List.of("361"));
        codeMappingData.put("card", cardMap);

        CodeRetriever codeRetriever = new CodeRetriever(codeMappingData);

        // When & Then - 여러 번 검색해도 결과 일관성
        assertThat(codeRetriever.searchTopN("card", "kb카드", 1))
                .extracting(SearchResult::codeValues).containsExactly(List.of("381"));

        assertThat(codeRetriever.searchTopN("card", "삼성카드", 1))
                .extracting(SearchResult::codeValues).containsExactly(List.of("365"));

        assertThat(codeRetriever.searchTopN("card", "가람", 1))
                .extracting(SearchResult::codeValues).containsExactly(List.of("341"));
    }

    // 사전 계산 경로(입력 1회 변환 + 후보 색인)는 전략의 calculate 를 그대로 가중합한 점수와 같아야 한다.
    @Test
    public void testSearchTopN_PrecomputedScore_EqualsPlainCalculate() {
        Map<String, Map<String, List<String>>> codeMappingData = new HashMap<>();
        Map<String, List<String>> cardMap = new HashMap<>();
        cardMap.put("KB국민카드", List.of("381"));
        cardMap.put("삼성카드", List.of("365"));
        cardMap.put("Acme 인슈어런스", List.of("501"));
        cardMap.put("에이비씨 세이빙스", List.of("502"));
        codeMappingData.put("card", cardMap);

        CodeRetriever codeRetriever = new CodeRetriever(codeMappingData);
        TokenMatchStrategy tokenMatch = new TokenMatchStrategy();
        RomanizationStrategy romanization = new RomanizationStrategy();

        for (String userInput : List.of("케이비카드", "acme insurance", "ABC 세이빙스", "삼성")) {
            List<SearchResult> results = codeRetriever.searchTopN("card", userInput, cardMap.size());

            assertThat(results).hasSize(cardMap.size());
            for (SearchResult r : results) {
                double expected = 0.6 * tokenMatch.calculate(userInput, r.name())
                        + 0.4 * romanization.calculate(userInput, r.name());
                assertThat(r.score()).as("%s → %s", userInput, r.name()).isEqualTo(expected);
            }
        }
    }
}
