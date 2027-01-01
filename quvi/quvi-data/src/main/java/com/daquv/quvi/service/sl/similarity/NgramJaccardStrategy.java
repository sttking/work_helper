package com.daquv.quvi.service.sl.similarity;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Character n-gram Jaccard 유사도 전략.
 *
 * <p>한글 jargon ("외화송금" vs "외화송금수수료")의 부분 매칭에 강함.
 * stdlib only (외부 의존성 없음).
 *
 * <p>기본 n=2 (bigram). 빈 입력은 0.0.
 */
public class NgramJaccardStrategy implements SimilarityStrategy {

    private final int n;

    public NgramJaccardStrategy() {
        this(2);
    }

    public NgramJaccardStrategy(int n) {
        if (n < 1) {
            throw new IllegalArgumentException("n must be >= 1, got " + n);
        }
        this.n = n;
    }

    @Override
    public double calculate(String text1, String text2) {
        Set<String> a = ngrams(text1);
        Set<String> b = ngrams(text2);
        if (a.isEmpty() || b.isEmpty()) {
            return 0.0;
        }
        int intersection = 0;
        for (String g : a) {
            if (b.contains(g)) intersection++;
        }
        int union = a.size() + b.size() - intersection;
        return union == 0 ? 0.0 : (double) intersection / union;
    }

    @Override
    public String name() {
        return "NgramJaccard(" + n + ")";
    }

    Set<String> ngrams(String text) {
        if (text == null || text.isBlank()) {
            return Set.of();
        }
        String normalized = text.toLowerCase(Locale.ROOT);
        if (normalized.length() < n) {
            return Set.of(normalized);
        }
        Set<String> result = new HashSet<>(Math.max(8, normalized.length() - n + 1));
        for (int i = 0; i + n <= normalized.length(); i++) {
            result.add(normalized.substring(i, i + n));
        }
        return result;
    }
}
