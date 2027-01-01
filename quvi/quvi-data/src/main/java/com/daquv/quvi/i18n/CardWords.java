package com.daquv.quvi.i18n;

import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.type.TypeReference;

import java.io.IOException;
import java.io.InputStream;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 확인 카드가 사람에게 하는 말 — 언어마다 파일 하나({@code words/card.<language>.json}). 코드는 열쇠로만 부르고 어느 언어인지 가르지 않는다.
 *
 * <p>함정: 카드를 세우는 도구는 사람의 언어를 인자로 받지 않는다 — 그 사람의 요청을 받은 문이 {@link #speak} 로 건다. 걸지 않은 자리의
 * 말은 영어다.
 */
public final class CardWords {

    private static final Pattern HOLE = Pattern.compile("\\{(\\w+)}");
    private static final Map<UiLanguage, Map<String, String>> SENTENCES = read();
    private static final ThreadLocal<Supplier<UiLanguage>> SPOKEN = new ThreadLocal<>();

    private CardWords() {
    }

    /** 닫으면 앞서 걸린 언어로 돌아간다 — 건 스레드에서 닫는다. */
    public interface Scope extends AutoCloseable {
        @Override
        void close();
    }

    /** @param language 첫 말에서 한 번 읽는다 — 카드가 서지 않는 요청은 사람의 언어를 읽지 않는다 */
    public static Scope speak(Supplier<UiLanguage> language) {
        Supplier<UiLanguage> before = SPOKEN.get();
        UiLanguage[] read = new UiLanguage[1];
        SPOKEN.set(() -> read[0] == null ? read[0] = language.get() : read[0]);
        return () -> {
            if (before == null) {
                SPOKEN.remove();
            } else {
                SPOKEN.set(before);
            }
        };
    }

    public static UiLanguage language() {
        return spoken().orElse(UiLanguage.EN);
    }

    /** 이 스레드에 걸린 언어 — 걸지 않았으면 빈 값이다. */
    public static Optional<UiLanguage> spoken() {
        Supplier<UiLanguage> spoken = SPOKEN.get();
        return Optional.ofNullable(spoken == null ? null : spoken.get());
    }

    /**
     * @param holes 자리의 이름과 값을 번갈아 — 값이 {@link Said} 면 같은 언어로 읽는다
     * @throws IllegalArgumentException 그 열쇠의 문장이 없다
     */
    static String in(UiLanguage language, String key, Map<String, Object> holes) {
        String sentence = SENTENCES.get(language).get(key);
        if (sentence == null) {
            throw new IllegalArgumentException("no card sentence " + key + " in " + language.code());
        }
        return HOLE.matcher(sentence).replaceAll(m -> {
            Object value = holes.get(m.group(1));
            return Matcher.quoteReplacement(value == null ? m.group()
                    : value instanceof Said said ? said.in(language) : String.valueOf(value));
        });
    }

    /** 어느 언어에든 그 열쇠의 문장이 있는가. */
    public static boolean has(String key) {
        return SENTENCES.values().stream().allMatch(s -> s.containsKey(key));
    }

    static Map<UiLanguage, Map<String, String>> sentences() {
        return SENTENCES;
    }

    private static Map<UiLanguage, Map<String, String>> read() {
        Map<UiLanguage, Map<String, String>> out = new EnumMap<>(UiLanguage.class);
        for (UiLanguage language : UiLanguage.values()) {
            String path = "/words/card." + language.code().toLowerCase(Locale.ROOT) + ".json";
            try (InputStream in = CardWords.class.getResourceAsStream(path)) {
                out.put(language, JsonMappers.DEFAULT.readValue(in, new TypeReference<Map<String, String>>() { }));
            } catch (IOException e) {
                throw new IllegalStateException(path, e);
            }
        }
        return out;
    }
}
