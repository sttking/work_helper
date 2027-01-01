package com.daquv.quvi.service.sl.similarity;

import java.util.List;

/**
 * {@link SimilarityStrategy#calculateWithPrecomputed} 에 넘기는, 한 문자열을 미리 변환해 둔 값.
 *
 * <p>⚠️ {@code lower}/{@code tokens}/{@code romanized} 는 <b>{@code text} 를 변환한 결과여야 한다</b>
 * ({@code text.toLowerCase(Locale.ROOT)}, {@link TokenMatchStrategy#tokenize},
 * {@link RomanizationStrategy#romanize}) — 다른 문자열의 것이 섞이면 점수가 조용히 틀린다.
 * {@code text} 가 null 이면 {@code lower} 도 null 이다.
 */
public record PrecomputedText(String text, String lower, List<String> tokens, String romanized) {
}
