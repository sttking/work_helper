package com.daquv.quviagent.words;

import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.core.type.TypeReference;

/**
 * The sentences quring-agent itself says to a person, or to their agent for them — one file per language,
 * {@code resources/words/<language>.json}. A sentence missing in a language is said in English.
 *
 * <p>Whose language it is belongs to the work, not to the code that says it: a door sets it for the person it serves
 * ({@link PersonLanguage#speakTo}), and work handed to another thread takes it along ({@link #carry}).
 */
public final class Words {

    /** The screen languages there are. A new one is its file and its name here. */
    public static final List<String> LANGUAGES = List.of("en", "ko");
    private static final String ENGLISH = "en";
    // Where no door has set one, the sentence is what it was before there were two.
    public static final String UNSET = "ko";
    private static final Pattern HOLE = Pattern.compile("\\{(\\w+)}");
    private static final Map<String, Map<String, String>> SENTENCES = read();
    private static final ThreadLocal<Supplier<String>> SPOKEN = new ThreadLocal<>();

    private Words() {
    }

    /** The language of a piece of work, until it is closed on the same thread. */
    public interface Scope extends AutoCloseable {
        @Override
        void close();
    }

    public static Scope speak(String language) {
        return speak(() -> language);
    }

    /** @param language asked once, at the first sentence — most work says none */
    public static Scope speak(Supplier<String> language) {
        return bind(new Once(language));
    }

    private static Scope bind(Supplier<String> language) {
        Supplier<String> before = SPOKEN.get();
        SPOKEN.set(language);
        return () -> {
            if (before == null) {
                SPOKEN.remove();
            } else {
                SPOKEN.set(before);
            }
        };
    }

    /** {@code work} in the language spoken here, whichever thread runs it. */
    public static Runnable carry(Runnable work) {
        Supplier<Scope> here = capture();
        return () -> {
            try (Scope spoken = here.get()) {
                work.run();
            }
        };
    }

    /** What is spoken here, to be bound on another thread. */
    public static Supplier<Scope> capture() {
        Supplier<String> language = SPOKEN.get();
        return () -> bind(language);
    }

    public static String language() {
        Supplier<String> language = SPOKEN.get();
        return language == null || language.get() == null ? UNSET : language.get();
    }

    /** Its name in English, for an instruction to a model; null for what is no screen language. */
    public static String nameOf(String language) {
        return language != null && LANGUAGES.contains(language) ? in(language, "language.name") : null;
    }

    /** @param values a hole's name and its value, in turn; a value is put in as it is */
    public static String say(String key, Object... values) {
        return in(language(), key, values);
    }

    /** @param language null as where no door has set one */
    public static String in(String language, String key, Object... values) {
        String sentence = SENTENCES.getOrDefault(language == null ? UNSET : language, Map.of()).get(key);
        if (sentence == null) {
            sentence = SENTENCES.get(ENGLISH).get(key);
        }
        if (sentence == null) {
            throw new IllegalArgumentException("no sentence " + key);
        }
        Map<String, String> put = new LinkedHashMap<>();
        for (int i = 0; i < values.length; i += 2) {
            put.put((String) values[i], String.valueOf(values[i + 1]));
        }
        return HOLE.matcher(sentence).replaceAll(m -> Matcher.quoteReplacement(put.getOrDefault(m.group(1), m.group())));
    }

    /** In English whatever is spoken here — for what an agent reads or a fingerprint is made of. */
    public static String english(String key, Object... values) {
        return in(ENGLISH, key, values);
    }

    /** The sentences whose key starts with {@code prefix}, their holes still open — for a program that says them itself. */
    public static Map<String, String> under(String prefix) {
        return SENTENCES.get(ENGLISH).keySet().stream().filter(key -> key.startsWith(prefix))
                .collect(Collectors.toMap(key -> key, key -> say(key), (a, b) -> a, LinkedHashMap::new));
    }

    public static boolean has(String key) {
        return SENTENCES.get(ENGLISH).containsKey(key);
    }

    /** What a door has set, or null where none has. */
    public static String spoken() {
        Supplier<String> language = SPOKEN.get();
        return language == null ? null : language.get();
    }

    /** The sentence in every language, for reading back what was kept in one of them. */
    public static List<String> every(String key) {
        return SENTENCES.values().stream().map(s -> s.get(key)).filter(s -> s != null).toList();
    }

    private static final class Once implements Supplier<String> {

        private final Supplier<String> asked;
        private volatile String answer;

        Once(Supplier<String> asked) {
            this.asked = asked;
        }

        @Override
        public String get() {
            if (answer == null) {
                answer = asked.get();
            }
            return answer;
        }
    }

    public static Map<String, Map<String, String>> sentences() {
        return SENTENCES;
    }

    private static Map<String, Map<String, String>> read() {
        Map<String, Map<String, String>> out = new LinkedHashMap<>();
        for (String language : LANGUAGES) {
            String path = "/words/" + language + ".json";
            try (InputStream in = Words.class.getResourceAsStream(path)) {
                out.put(language, JsonMappers.DEFAULT.readValue(in, new TypeReference<Map<String, String>>() { }));
            } catch (IOException e) {
                throw new IllegalStateException(path, e);
            }
        }
        return out;
    }
}
