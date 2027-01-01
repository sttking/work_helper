package com.daquv.quvi.service.sl.codemapping;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.daquv.quvi.service.sl.similarity.PrecomputedText;
import com.daquv.quvi.service.sl.similarity.RomanizationStrategy;
import com.daquv.quvi.service.sl.similarity.SimilarityStrategy;
import com.daquv.quvi.service.sl.similarity.TokenMatchStrategy;

import lombok.extern.slf4j.Slf4j;

/**
 * 사용자가 말한 한글명에 가장 가까운 코드값을 찾는다. 여러 유사도 전략을 가중 합산한다.
 *
 * <p><b>생성자에서 전체 데이터의 인덱스를 빌드한다</b> — 매핑이 바뀌면 이 객체를 다시 만들어야
 * 하고, 인스턴스를 오래 들고 있으면 stale 해진다.
 */
@Slf4j
public class CodeRetriever {

    public record SearchResult(String name, List<String> codeValues, double score, int rank) {}

    public record WeightedStrategy(SimilarityStrategy strategy, double weight) {}

    // columnHint -> Map<한글명, 코드값들>
    private final Map<String, Map<String, List<String>>> codeMappingData;
    private final List<WeightedStrategy> strategies;

    // === 사전 계산 인덱스 ===
    // columnHint → name → 소문자·토큰·로마자
    private final Map<String, Map<String, PrecomputedText>> precomputedIndex;
    // columnHint → token → Set<name> (역인덱스)
    private final Map<String, Map<String, Set<String>>> invertedTokenIndex;

    private final TokenMatchStrategy tokenMatchStrategy = new TokenMatchStrategy();
    private final RomanizationStrategy romanizationStrategy = new RomanizationStrategy();

    /** 기본 가중치 — TokenMatch 0.6 + Romanization 0.4. */
    public CodeRetriever(Map<String, Map<String, List<String>>> codeMappingData) {
        this(codeMappingData, List.of(
                new WeightedStrategy(new TokenMatchStrategy(), 0.6),
                new WeightedStrategy(new RomanizationStrategy(), 0.4)
        ));
    }

    /**
     * ⚠️ 데이터가 크면 인덱스 빌드가 비싸다 — 요청마다 새로 만들지 말 것.
     * {@code codeMappingData} 는 방어 복사된다.
     */
    public CodeRetriever(Map<String, Map<String, List<String>>> codeMappingData, List<WeightedStrategy> strategies) {
        this.codeMappingData = codeMappingData != null ? new HashMap<>(codeMappingData) : new HashMap<>();
        this.strategies = List.copyOf(strategies);

        this.precomputedIndex = new HashMap<>();
        this.invertedTokenIndex = new HashMap<>();
        buildIndex();

        log.info("CodeRetriever Initialized with data: {} columnHints, strategies: {}",
                this.codeMappingData.size(),
                this.strategies.stream().map(ws -> ws.strategy().name() + "(" + ws.weight() + ")").toList());
    }

    /**
     * @return score 내림차순. {@code columnHint} 에 데이터가 없으면 <b>빈 목록</b>(예외 아님).
     *         {@code rank} 는 여기서 1-based 로 다시 매겨진다 — 스코어링 시점의 값은 버려진다.
     */
    public List<SearchResult> searchTopN(String columnHint, String userInput, int topN) {
        Map<String, List<String>> nameToCodeMap = codeMappingData.get(columnHint);
        if (nameToCodeMap == null || nameToCodeMap.isEmpty()) {
            // 등록만 되고 아직 수집 전인 mapping 은 빈 map 으로 실리는 정상 상태라, literal 마다 WARN 하면 진짜 WARN 이 묻힌다.
            log.debug("ColumnHint에 해당하는 데이터가 없습니다: {}", columnHint);
            return List.of();
        }

        // 입력은 후보와 무관하다 — 후보마다 토큰화·로마자 변환을 다시 하지 않도록 한 번만 만든다.
        PrecomputedText input = precompute(userInput);
        Set<String> candidates = filterCandidates(columnHint, input, nameToCodeMap);

        Map<String, PrecomputedText> filterPrecomputedIndex = precomputedIndex.getOrDefault(columnHint, Map.of());

        List<SearchResult> results = new ArrayList<>();
        for (String candidateName : candidates) {
            List<String> codeValues = nameToCodeMap.get(candidateName);
            if (codeValues == null) continue;

            PrecomputedText candidate = filterPrecomputedIndex.get(candidateName);
            if (candidate == null) {
                candidate = precompute(candidateName);
            }
            double similarity = calculateSimilarityWithPrecomputed(input, candidate);
            results.add(new SearchResult(candidateName, codeValues, similarity, 0));
        }

        results.sort(Comparator.comparingDouble(SearchResult::score).reversed());

        int limit = Math.min(topN, results.size());
        List<SearchResult> topResults = new ArrayList<>(limit);
        for (int i = 0; i < limit; i++) {
            SearchResult r = results.get(i);
            topResults.add(new SearchResult(r.name(), r.codeValues(), r.score(), i + 1));
        }

        return topResults;
    }

    // ==================== private ====================


    private void buildIndex() {
        for (Map.Entry<String, Map<String, List<String>>> filterEntry : codeMappingData.entrySet()) {
            String columnHint = filterEntry.getKey();
            Map<String, List<String>> nameToCodeMap = filterEntry.getValue();

            Map<String, PrecomputedText> namePrecomputed = new HashMap<>();
            Map<String, Set<String>> invertedTokens = new HashMap<>();

            for (String name : nameToCodeMap.keySet()) {
                PrecomputedText precomputed = precompute(name);
                namePrecomputed.put(name, precomputed);

                // 역인덱스: 토큰 → 그 토큰을 포함하는 name 집합
                for (String token : precomputed.tokens()) {
                    invertedTokens.computeIfAbsent(token, k -> new HashSet<>()).add(name);
                }
            }

            precomputedIndex.put(columnHint, namePrecomputed);
            invertedTokenIndex.put(columnHint, invertedTokens);
        }
    }

    private PrecomputedText precompute(String text) {
        return new PrecomputedText(
                text,
                text != null ? text.toLowerCase(Locale.ROOT) : null,
                tokenMatchStrategy.tokenize(text),
                romanizationStrategy.romanize(text));
    }

    /**
     * <b>좁히지 못하면 전체를 돌려준다</b> — 이 메서드는 정확도가 아니라 비용만 줄인다. 어느 경로로
     * 빠져도 결과 집합이 줄기만 할 뿐 매칭이 누락되지는 않는다.
     */
    private Set<String> filterCandidates(String columnHint, PrecomputedText input, Map<String, List<String>> nameToCodeMap) {
        // 100건 이하면 인덱스를 타는 비용이 전수 순회보다 비싸다.
        if (nameToCodeMap.size() <= 100) {
            return nameToCodeMap.keySet();
        }

        Map<String, Set<String>> invertedTokens = invertedTokenIndex.get(columnHint);
        if (invertedTokens == null || invertedTokens.isEmpty()) {
            return nameToCodeMap.keySet();
        }

        List<String> inputTokens = input.tokens();
        if (inputTokens.isEmpty()) {
            return nameToCodeMap.keySet();
        }

        Set<String> candidates = new HashSet<>();
        for (String inputToken : inputTokens) {
            Set<String> exactMatches = invertedTokens.get(inputToken);
            if (exactMatches != null) {
                candidates.addAll(exactMatches);
            }

            // ⚠️ 부분 문자열 매칭은 역인덱스 전체를 훑는다 — 여기서 O(입력토큰 × 전체토큰)이라
            // 색인의 이점이 사라진다. 후보가 크게 늘면 이 루프부터 볼 것.
            for (Map.Entry<String, Set<String>> tokenEntry : invertedTokens.entrySet()) {
                if (tokenEntry.getKey().contains(inputToken) || inputToken.contains(tokenEntry.getKey())) {
                    candidates.addAll(tokenEntry.getValue());
                }
            }
        }

        if (!candidates.isEmpty()) {
            return candidates;
        }

        // 토큰이 하나도 안 걸리면 로마자로 한 번 더 — 표기가 갈린 입력(영문/오타)을 건진다.
        String romanizedInput = input.romanized();
        if (!romanizedInput.isEmpty()) {
            Map<String, PrecomputedText> filterPrecomputed = precomputedIndex.get(columnHint);
            if (filterPrecomputed != null) {
                for (Map.Entry<String, PrecomputedText> entry : filterPrecomputed.entrySet()) {
                    String candidateRomanized = entry.getValue().romanized();
                    if (candidateRomanized.startsWith(romanizedInput)
                            || romanizedInput.startsWith(candidateRomanized)
                            || candidateRomanized.contains(romanizedInput)
                            || romanizedInput.contains(candidateRomanized)) {
                        candidates.add(entry.getKey());
                    }
                }
            }
        }

        // 어느 좁히기도 안 걸린 경우.
        if (candidates.isEmpty()) {
            return nameToCodeMap.keySet();
        }

        return candidates;
    }


    private double calculateSimilarityWithPrecomputed(PrecomputedText input, PrecomputedText candidate) {
        double score = 0.0;
        for (WeightedStrategy ws : strategies) {
            score += ws.weight() * ws.strategy().calculateWithPrecomputed(input, candidate);
        }
        return score;
    }
}
