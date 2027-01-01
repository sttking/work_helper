package com.daquv.quvi.service.sl.similarity;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Token set Jaccard 유사도 전략.
 *
 * <p>{@link TokenMatchStrategy} 가 입력 토큰의 <i>recall</i> 만 보는 것과 달리 양방향
 * (recall × precision 결합)을 본다 — 후보가 길기만 해도 점수가 오르는 것을 막는다.
 *
 * <p>외부 의존성 없음 — Java {@code String.split} + {@code HashSet} 만 사용.
 */
public class TokenSetJaccardStrategy implements SimilarityStrategy {

    @Override
    public double calculate(String text1, String text2) {
        Set<String> a = tokens(text1);
        Set<String> b = tokens(text2);
        if (a.isEmpty() || b.isEmpty()) {
            return 0.0;
        }
        int intersection = 0;
        for (String t : a) {
            if (b.contains(t)) intersection++;
        }
        int union = a.size() + b.size() - intersection;
        return union == 0 ? 0.0 : (double) intersection / union;
    }

    @Override
    public String name() {
        return "TokenSetJaccard";
    }

    // 라벨 freeze 게이트(LabelInvarianceScorer)가 동일 토큰화 규칙을 공유한다 — public 유지.
    public static Set<String> tokens(String text) {
        if (text == null || text.isBlank()) {
            return Set.of();
        }
        String[] parts = text.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+");
        Set<String> result = new HashSet<>(parts.length);
        for (String p : parts) {
            if (!p.isEmpty()) result.add(p);
        }
        return result;
    }
}
