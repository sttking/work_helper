package com.daquv.quvi.i18n;

import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * 확인 카드에 설 말 하나 — 어느 언어로든 읽힌다. 사람의 카드는 그 사람의 언어로, agent 에게 하는 말은 영어로 같은 것을 읽는다.
 *
 * <p>계약: 고객의 값·이름만 {@link #data} 로 만든다. 코드 이름이나 영어 문장을 {@code data} 로 싸면 카드에 날것으로 선다.
 */
public interface Said {

    String in(UiLanguage language);

    default String english() {
        return in(UiLanguage.EN);
    }

    /** 지금 카드를 읽을 사람의 언어로. */
    default String here() {
        return in(CardWords.language());
    }

    /**
     * @param holes 자리의 이름과 값을 번갈아. 값은 {@link Said} 이거나 고객의 값이다
     * @throws IllegalArgumentException 그 열쇠의 문장이 어느 언어에든 없다 — 문구 없는 카드는 세우지 못한다
     */
    static Said of(String key, Object... holes) {
        Map<String, Object> put = new LinkedHashMap<>();
        for (int i = 0; i < holes.length; i += 2) {
            put.put((String) holes[i], holes[i + 1] == null ? "" : holes[i + 1]);
        }
        for (UiLanguage language : UiLanguage.values()) {
            CardWords.in(language, key, put);
        }
        return language -> CardWords.in(language, key, put);
    }

    /** 고객의 값이나 이름 — 어느 언어에서도 그대로다. */
    static Said data(Object value) {
        String text = String.valueOf(value);
        return language -> text;
    }

    /** 이어지는 문장들. null 은 건너뛴다 */
    static Said all(Said... parts) {
        return joined(" ", Arrays.asList(parts));
    }

    static Said list(Collection<? extends Said> parts) {
        return joined(", ", parts);
    }

    private static Said joined(String between, Collection<? extends Said> parts) {
        var there = parts.stream().filter(Objects::nonNull).map(p -> (Said) p).toList();
        return language -> there.stream().map(p -> p.in(language)).collect(Collectors.joining(between));
    }
}
