package com.daquv.quviagent.areas;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import com.daquv.quviagent.words.Words;

/**
 * invariant — a card is read by the person who presses it: every operation of every area says in a sentence what it does, and
 * every item and every fixed value it can show has words. An area or a field that is added without them fails here, and so does
 * a row that is made past {@link AreaSupport}, where the words are looked up.
 *
 * <p>Rule: UX-I28
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example"})
class CardsSpeakThePersonsWordsTest {

    private static final Path MAIN = Path.of("src/main/java");
    private static final Pattern ITEM = Pattern.compile("(?<![\\w.])(?:change\\(|changed\\(\\s*\\w+,)\\s*\"([\\w.-]+)\"");
    private static final Pattern VALUE = Pattern.compile("CardValue\\.word\\(\\s*\"([\\w.-]+)\"");
    private static final Pattern PAST = Pattern.compile("new (?:ConfirmCard\\.)?Change\\(|ConfirmCard\\.lines\\(\\s*List\\.of\\(\\s*\"");
    private static final Pattern SENTENCE = Pattern.compile("(?:effects?|warnings?|says|lead(?:ing)?)(?:\\.add)?\\(\\s*\"[^\"]* [^\"]*\"");
    /** Codes that are the words themselves: product names and names a person chose. */
    private static final Pattern NAMES = Pattern.compile("[A-Z][\\w .-]*|[a-z]+-[\\w.-]+|\\d+");

    /** The Memory and Skill tools put up cards of their own, past the areas. */
    private static final String CONTEXT = "card.lead.context.";

    @Autowired
    private List<SettingArea> areas;

    @Test
    void every_operation_says_what_it_does_and_every_field_has_a_name() {
        List<String> unsaid = new ArrayList<>();
        for (SettingArea area : areas) {
            area.ops().stream().filter(op -> !"test".equals(op)).map(op -> "card.lead." + area.name() + "." + op)
                    .filter(key -> !Words.has(key)).forEach(unsaid::add);
            area.fields().stream().map(field -> "card.item." + field.name()).filter(key -> !Words.has(key)).forEach(unsaid::add);
        }
        assertThat(areas).hasSizeGreaterThan(50);
        assertThat(unsaid).isEmpty();
    }

    @Test
    void every_value_a_field_is_picked_from_has_words_or_is_a_name() {
        Map<String, List<String>> unsaid = new LinkedHashMap<>();
        for (SettingArea area : areas) {
            for (SettingField field : area.fields()) {
                List<String> codes = field.values().stream().filter(v -> !v.isEmpty() && !NAMES.matcher(v).matches()
                        && !Words.has("card.value." + field.name() + "." + v)).toList();
                if (!codes.isEmpty()) {
                    unsaid.put(area.name() + "." + field.name(), codes);
                }
            }
        }
        assertThat(unsaid).isEmpty();
    }

    @Test
    void no_lead_is_left_of_an_operation_that_is_gone() {
        Set<String> there = new TreeSet<>();
        areas.forEach(area -> area.ops().forEach(op -> there.add("card.lead." + area.name() + "." + op)));
        assertThat(Words.sentences().get("en").keySet().stream().filter(key -> key.startsWith("card.lead.") && !key.startsWith(CONTEXT)))
                .allSatisfy(key -> assertThat(there).anyMatch(lead -> key.equals(lead) || key.startsWith(lead + ".")));
    }

    @Test
    void every_item_and_value_the_code_names_is_there_and_no_row_is_made_without_words() throws IOException {
        List<String> missing = new ArrayList<>();
        try (Stream<Path> files = Files.walk(MAIN)) {
            for (Path file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                String code = Files.readString(file);
                if (code.contains("AreaSupport")) {
                    ITEM.matcher(code).results().map(m -> "card.item." + m.group(1)).filter(key -> !Words.has(key))
                            .forEach(key -> missing.add(file.getFileName() + " " + key));
                    SENTENCE.matcher(code).results().forEach(m -> missing.add(file.getFileName() + " says in one language: " + m.group()));
                }
                VALUE.matcher(code).results().map(m -> "card.value." + m.group(1)).filter(key -> !Words.has(key))
                        .forEach(key -> missing.add(file.getFileName() + " " + key));
                if (code.contains("ConfirmCard") && !file.getParent().endsWith("relay")) {
                    PAST.matcher(code).results().forEach(m -> missing.add(file.getFileName() + " makes a card without words: " + m.group()));
                }
            }
        }
        assertThat(missing).isEmpty();
    }
}
