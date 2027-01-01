package com.daquv.quviagent.relay;

import java.util.Collection;
import java.util.List;

import com.daquv.quviagent.words.Words;

/**
 * 확인 카드의 값 칸 하나.
 *
 * @param raw   저장된 그대로의 값 — 카드의 지문과 되물음이 이것으로 견준다. 말로만 있는 값이면 그 말의 영어, 없는 값이면 {@link #NO_RAW}
 * @param said  사람이 읽는 말(그 사람의 화면 언어)
 * @param coded 옮긴 말이 저장된 값을 가린다 — 카드가 원래 값을 접어 함께 싣는다
 */
public record CardValue(String raw, String said, boolean coded) {

    private static final String NO_RAW = "(none)";
    private static final String VALUE = "card.value.";

    /** 없는 값. */
    public static CardValue none() {
        return new CardValue(NO_RAW, Words.say("card.value.none"), false);
    }

    /** 말로만 있는 값(지워짐·새것 등) — {@code key} 는 {@code card.value.} 뒤의 이름이다. */
    public static CardValue word(String key, Object... values) {
        return new CardValue(Words.english(VALUE + key, values), Words.say(VALUE + key, values), false);
    }

    /** 코드로 저장된 값과 그 뜻 — 원래 값은 접혀서 함께 선다. */
    public static CardValue coded(Object raw, String said) {
        return new CardValue(String.valueOf(raw), said, true);
    }

    /**
     * 정해진 값들 가운데 하나 — 뜻은 {@code card.value.<field>.<값>} 이다. 문구가 없는 값은 그대로 선다: 모르는 값을 숨기지 않는다.
     */
    public static CardValue code(String field, Object raw) {
        if (raw == null || String.valueOf(raw).isEmpty()) {
            return none();
        }
        String key = VALUE + field + "." + raw;
        return Words.has(key) ? coded(raw, Words.say(key)) : of(String.valueOf(raw));
    }

    /**
     * 자바 값 하나를 칸으로. 문자열은 사람이 지은 값으로 읽는다 — 코드 값은 {@link #code}, 말은 {@link #word} 로 넘긴다.
     */
    public static CardValue of(Object value) {
        if (value == null || value instanceof String text && text.isEmpty()) {
            return none();
        }
        if (value instanceof CardValue there) {
            return there;
        }
        if (value instanceof Boolean on) {
            return new CardValue(String.valueOf(on), Words.say(on ? "card.value.on" : "card.value.off"), false);
        }
        if (value instanceof Collection<?> many) {
            List<CardValue> each = many.stream().map(CardValue::of).toList();
            return each.isEmpty() ? none() : new CardValue(String.join(", ", each.stream().map(CardValue::raw).toList()),
                    String.join(", ", each.stream().map(CardValue::said).toList()), each.stream().anyMatch(CardValue::coded));
        }
        return new CardValue(String.valueOf(value), String.valueOf(value), false);
    }
}
