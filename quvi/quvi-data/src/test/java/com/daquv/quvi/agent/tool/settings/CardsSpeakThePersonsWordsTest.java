package com.daquv.quvi.agent.tool.settings;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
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

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.i18n.CardWords;
import com.daquv.quvi.dto.pipeline.PipelineDefinition;

/**
 * Purpose: invariant — a card is read by the person who presses it: every operation of every setting area says in a
 * sentence what it does, and every field, every fixed value and every part of a Pipeline definition it can show has words.
 * An area, a field or a definition part added without them fails here.
 *
 * Rule: UX-I28
 */
class CardsSpeakThePersonsWordsTest extends BaseIntegrationTest {

    private static final Path MAIN = Path.of("src/main/java");
    private static final Pattern WORD = Pattern.compile("(?:Said\\.of|CardValue\\.word)\\(\\s*\"([\\w.-]+)\"\\s*[,)]");
    private static final Pattern ITEM = Pattern.compile("Change\\.of\\(\\s*\"([\\w.-]+)\"\\s*,");
    /** Codes that are the words themselves: product names and names a person chose. */
    private static final Pattern NAMES = Pattern.compile("[A-Z][\\w .-]*|[a-z]+-[\\w.-]+|\\d+");

    @Autowired private List<SettingArea> areas;

    @Test
    void everyOperationSaysWhatItDoesAndEveryFieldHasAName() {
        Set<String> unsaid = new TreeSet<>();
        for (SettingArea area : areas) {
            area.ops().stream().map(op -> "lead." + area.name() + "." + op).filter(key -> !CardWords.has(key))
                    .forEach(unsaid::add);
            area.fields().stream().map(field -> "item." + field.name()).filter(key -> !CardWords.has(key))
                    .forEach(unsaid::add);
        }
        assertThat(areas).hasSizeGreaterThan(45);
        assertThat(unsaid).isEmpty();
    }

    @Test
    void everyValueAFieldIsPickedFromHasWordsOrIsAName() {
        Map<String, List<String>> unsaid = new LinkedHashMap<>();
        for (SettingArea area : areas) {
            for (SettingField field : area.fields()) {
                List<String> codes = (field.values() == null ? List.<String>of() : field.values()).stream()
                        .filter(v -> !v.isEmpty() && !NAMES.matcher(v).matches()
                                && !CardWords.has("value." + field.name() + "." + v)).toList();
                if (!codes.isEmpty()) {
                    unsaid.put(area.name() + "." + field.name(), codes);
                }
            }
        }
        assertThat(unsaid).isEmpty();
    }

    @Test
    void everyPartOfAPipelineDefinitionHasAName() {
        Set<String> unsaid = new TreeSet<>();
        parts(PipelineDefinition.class, new ArrayList<>(), unsaid);
        assertThat(unsaid).isEmpty();
    }

    @Test
    void everyWordTheCodeNamesIsThere() throws IOException {
        Set<String> missing = new TreeSet<>();
        try (Stream<Path> files = Files.walk(MAIN)) {
            for (Path file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                String code = Files.readString(file);
                WORD.matcher(code).results().map(m -> m.group(1)).filter(key -> !CardWords.has(key))
                        .forEach(key -> missing.add(file.getFileName() + " " + key));
                ITEM.matcher(code).results().map(m -> "item." + m.group(1)).filter(key -> !CardWords.has(key))
                        .forEach(key -> missing.add(file.getFileName() + " " + key));
            }
        }
        assertThat(missing).isEmpty();
    }

    private static void parts(Class<?> type, List<Class<?>> seen, Set<String> unsaid) {
        if (!type.isRecord() || seen.contains(type)) {
            return;
        }
        seen.add(type);
        for (RecordComponent part : type.getRecordComponents()) {
            if (!CardWords.has("def." + part.getName())) {
                unsaid.add(type.getSimpleName() + "." + part.getName());
            }
            classes(part.getGenericType()).forEach(inner -> parts(inner, seen, unsaid));
        }
    }

    private static List<Class<?>> classes(Type type) {
        if (type instanceof ParameterizedType many) {
            return Stream.of(many.getActualTypeArguments()).flatMap(t -> classes(t).stream()).toList();
        }
        return type instanceof Class<?> one ? List.of(one) : List.of();
    }
}
