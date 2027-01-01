package com.daquv.quviagent.words;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.core.type.TypeReference;

/**
 * invariant — every language says every sentence with the same values in it, and work keeps the language of the person it is for.
 *
 * <p>Rule: UX-I18
 */
class WordsTest {

    private static final Pattern HOLE = Pattern.compile("\\{(\\w+)}");
    private static final Pattern NAMED = Pattern.compile("\"([a-zA-Z]\\w*(?:\\.[\\w-]+)+)\"");
    private static final Pattern SAID = Pattern.compile("\\b(?:say|every|english)\\(\\s*\"([a-zA-Z]\\w*\\.[\\w.-]*\\w)\"");
    // Put together from a field, a value or an operation: CardsSpeakThePersonsWordsTest holds these to what they are made of.
    private static final Pattern MADE = Pattern.compile("\"(card\\.[\\w.-]*\\.)\"");

    private static final Path SHIM = Path.of("sandbox", "remote-shim");
    private static final Pattern SHIM_SAID = Pattern.compile("'(shim\\.\\w+)'");

    @Test
    void every_language_has_the_same_sentences_with_the_same_holes() {
        Map<String, String> english = Words.sentences().get("en");
        Words.sentences().forEach((language, sentences) -> {
            assertThat(sentences.keySet()).as(language).isEqualTo(english.keySet());
            sentences.forEach((key, sentence) -> assertThat(holes(sentence)).as(language + " " + key).isEqualTo(holes(english.get(key))));
        });
    }

    @Test
    void no_korean_is_left_in_the_english_sentences() {
        assertThat(Words.sentences().get("en").values()).noneMatch(s -> s.codePoints()
                .anyMatch(c -> Character.UnicodeScript.of(c) == Character.UnicodeScript.HANGUL));
    }

    @Test
    void the_sandboxs_commands_carry_the_english_sentences_as_they_are_here() throws IOException {
        Map<String, String> copy = JsonMappers.DEFAULT.readValue(SHIM.resolve("words.json").toFile(), new TypeReference<>() { });
        try (Words.Scope spoken = Words.speak("en")) {
            assertThat(copy).isNotEmpty().isEqualTo(Words.under("shim."));
        }
    }

    @Test
    void the_code_says_no_sentence_that_is_not_there_and_none_is_left_over() throws IOException {
        Set<String> said = new TreeSet<>();
        Set<String> named = new TreeSet<>();
        Set<String> made = new TreeSet<>();
        try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
            for (Path file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                String code = Files.readString(file);
                SAID.matcher(code).results().forEach(m -> said.add(m.group(1)));
                NAMED.matcher(code).results().forEach(m -> named.add(m.group(1)));
                MADE.matcher(code).results().forEach(m -> made.add(m.group(1)));
            }
        }
        for (String shim : List.of("remote.mjs", "ssh.mjs", "scp.mjs", "secret.mjs")) {
            SHIM_SAID.matcher(Files.readString(SHIM.resolve(shim))).results().forEach(m -> {
                said.add(m.group(1));
                named.add(m.group(1));
            });
        }
        Set<String> there = Words.sentences().get("en").keySet();
        assertThat(there).containsAll(said);
        assertThat(there.stream().filter(key -> made.stream().noneMatch(key::startsWith))).allSatisfy(key -> assertThat(named).contains(key));
    }

    @Test
    void a_language_without_a_file_is_spoken_in_english_and_unset_work_as_it_was_before() {
        assertThat(Words.in("fr", "oauth.pageTitle")).isEqualTo("Account connection");
        assertThat(Words.say("oauth.pageTitle")).isEqualTo("계정 연결");
    }

    @Test
    void every_language_in_the_list_has_its_file_and_its_name_and_no_file_is_left_out_of_it() throws IOException {
        try (Stream<Path> files = Files.list(Path.of("src/main/resources/words"))) {
            assertThat(files.map(f -> f.getFileName().toString().replace(".json", ""))).containsExactlyInAnyOrderElementsOf(Words.LANGUAGES);
        }
        assertThat(Words.LANGUAGES).allSatisfy(l -> assertThat(Words.nameOf(l)).isNotBlank());
        assertThat(Words.nameOf("fr")).isNull();
    }

    @Test
    void only_the_words_files_and_their_list_name_a_language() throws IOException {
        // What reads quvi-data's columns or knows titles stored under an old name.
        Set<String> allowed = Set.of("Words.java", "QuviScreenTexts.java", "DefaultChatTitles.java", "SubSessionMessages.java");
        Pattern named = Pattern.compile("\"(?:en|ko)\"");
        try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
            for (Path file : files.filter(f -> f.toString().endsWith(".java") && !allowed.contains(f.getFileName().toString())).toList()) {
                assertThat(named.matcher(Files.readString(file)).results()).as(file.toString()).isEmpty();
            }
        }
    }

    @Test
    void a_value_is_put_in_as_it_is() {
        assertThat(Words.in("en", "oauth.cancelled", "error", "$1 \\ {error}")).endsWith(": $1 \\ {error}");
    }

    @Test
    void work_handed_to_another_thread_speaks_the_language_it_was_handed_over_in() throws InterruptedException {
        AtomicReference<String> there = new AtomicReference<>();
        Thread other;
        try (Words.Scope spoken = Words.speak("en")) {
            other = new Thread(Words.carry(() -> there.set(Words.language())));
        }
        other.start();
        other.join();
        assertThat(there).hasValue("en");
        assertThat(Words.language()).isEqualTo("ko");
    }

    @Test
    void the_language_is_looked_up_once_and_only_when_something_is_said() {
        AtomicInteger asked = new AtomicInteger();
        try (Words.Scope spoken = Words.speak(() -> {
            asked.incrementAndGet();
            return "en";
        })) {
            assertThat(asked).hasValue(0);
            Words.say("oauth.pageTitle");
            Words.say("oauth.pageTitle");
        }
        assertThat(asked).hasValue(1);
    }

    private static Set<String> holes(String sentence) {
        return HOLE.matcher(sentence).results().map(m -> m.group(1)).collect(Collectors.toSet());
    }
}
