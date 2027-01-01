package com.daquv.quvi.service.sl.similarity;

import org.apache.commons.text.similarity.JaroWinklerSimilarity;
import org.apache.commons.text.similarity.LevenshteinDistance;

/**
 * 한글 로마자 변환 유사도 전략
 *
 * 한글을 표준 로마자 표기(Revised Romanization)로 변환한 뒤
 * 문자열 유사도를 비교합니다.
 *
 * 예: "삼성" → "samseong", "samsung" vs "samseong" → 높은 유사도
 */
public class RomanizationStrategy implements SimilarityStrategy {

    private final JaroWinklerSimilarity jaroWinkler = new JaroWinklerSimilarity();
    private final LevenshteinDistance levenshtein = new LevenshteinDistance(null);

    // 초성 (19개)
    private static final String[] INITIALS = {
            "g", "kk", "n", "d", "tt", "r", "m", "b", "pp",
            "s", "ss", "", "j", "jj", "ch", "k", "t", "p", "h"
    };

    // 중성 (21개)
    private static final String[] MEDIALS = {
            "a", "ae", "ya", "yae", "eo", "e", "yeo", "ye",
            "o", "wa", "wae", "oe", "yo",
            "u", "wo", "we", "wi", "yu",
            "eu", "ui", "i"
    };

    // 종성 (28개, 첫 번째는 종성 없음)
    private static final String[] FINALS = {
            "", "k", "k", "k", "n", "n", "n", "t",
            "l", "l", "m", "l", "l", "l", "l", "l",
            "m", "p", "p", "t", "t", "ng", "t", "t",
            "k", "t", "p", "t"
    };

    private static final int HANGUL_BASE = 0xAC00;
    private static final int HANGUL_END = 0xD7A3;
    private static final int MEDIAL_COUNT = 21;
    private static final int FINAL_COUNT = 28;

    @Override
    public double calculate(String text1, String text2) {
        String romanized1 = romanize(text1);
        String romanized2 = romanize(text2);
        return computeScore(romanized1, romanized2);
    }

    @Override
    public double calculateWithPrecomputed(PrecomputedText input, PrecomputedText candidate) {
        return computeScore(input.romanized(), candidate.romanized());
    }

    private double computeScore(String romanized1, String romanized2) {
        double jwScore = jaroWinkler.apply(romanized1, romanized2);
        int distance = levenshtein.apply(romanized1, romanized2);
        int maxLength = Math.max(romanized1.length(), romanized2.length());
        double normalizedLev = maxLength > 0 ? 1.0 - (double) distance / maxLength : 0.0;

        return 0.6 * jwScore + 0.4 * normalizedLev;
    }

    @Override
    public String name() {
        return "Romanization";
    }

    /** 비한글 문자는 lowercase 로 유지된다. null·빈 입력은 빈 문자열. */
    public String romanize(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }

        StringBuilder result = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch >= HANGUL_BASE && ch <= HANGUL_END) {
                int code = ch - HANGUL_BASE;
                int initialIndex = code / (MEDIAL_COUNT * FINAL_COUNT);
                int medialIndex = (code % (MEDIAL_COUNT * FINAL_COUNT)) / FINAL_COUNT;
                int finalIndex = code % FINAL_COUNT;

                result.append(INITIALS[initialIndex]);
                result.append(MEDIALS[medialIndex]);
                result.append(FINALS[finalIndex]);
            } else {
                result.append(Character.toLowerCase(ch));
            }
        }
        return result.toString();
    }
}
