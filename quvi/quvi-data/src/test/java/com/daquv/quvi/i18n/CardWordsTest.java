package com.daquv.quvi.i18n;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

/**
 * Purpose: invariant — a confirmation card says the same in every screen language: each sentence is there in all of them,
 * with the same holes, and an English card carries no Korean.
 *
 * Rule: UX-I28
 */
class CardWordsTest {

    private static final Pattern HOLE = Pattern.compile("\\{(\\w+)}");
    private static final Pattern HANGUL = Pattern.compile("[가-힣]");

    private final Map<String, String> korean = CardWords.sentences().get(UiLanguage.KO);
    private final Map<String, String> english = CardWords.sentences().get(UiLanguage.EN);

    @Test
    void everySentenceIsThereInBothLanguagesWithTheSameHoles() {
        assertThat(korean.keySet()).isEqualTo(english.keySet());
        assertThat(korean.keySet()).allSatisfy(key ->
                assertThat(holes(korean.get(key))).as(key).isEqualTo(holes(english.get(key))));
    }

    @Test
    void noSentenceIsEmptyAndTheEnglishHasNoKorean() {
        assertThat(List.of(korean, english)).allSatisfy(words -> assertThat(words.values()).noneMatch(String::isBlank));
        assertThat(english.values()).noneMatch(sentence -> HANGUL.matcher(sentence).find());
    }

    private static Set<String> holes(String sentence) {
        return HOLE.matcher(sentence).results().map(MatchResult::group).collect(Collectors.toSet());
    }
}
