package com.daquv.quvi.agent.tool.dto;

import com.daquv.quvi.i18n.CardWords;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.i18n.UiLanguage;

import java.util.Collection;
import java.util.List;

/**
 * 확인 카드의 값 칸 하나.
 *
 * @param raw   저장된 그대로의 값 — agent 가 읽는다. 말로만 있는 값이면 그 말의 영어. 없으면 null
 * @param said  사람이 읽는 말. null 이면 없는 값이다
 * @param coded 옮긴 말이 저장된 값을 가린다 — 카드가 원래 값을 접어 함께 싣는다
 */
public record CardValue(String raw, Said said, boolean coded) {

    /** 없는 값 — 「(없음)」으로 선다. */
    public static final CardValue NONE = new CardValue(null, null, false);

    /** 말로만 있는 값(지워짐·새것 등). */
    public static CardValue said(Said said) {
        return new CardValue(said.english(), said, false);
    }

    public static CardValue word(String key, Object... holes) {
        return said(Said.of(key, holes));
    }

    /** 코드로 저장된 값과 그 뜻 — 원래 값은 접혀서 함께 선다. */
    public static CardValue coded(Object raw, Said meaning) {
        return new CardValue(String.valueOf(raw), meaning, true);
    }

    /**
     * 정해진 값들 가운데 하나 — 뜻은 {@code value.<field>.<값>} 이다. 문구가 없는 값은 그대로 선다: 모르는 값을 숨기지 않는다.
     */
    public static CardValue code(String field, Object raw) {
        if (raw == null || String.valueOf(raw).isEmpty()) {
            return NONE;
        }
        String key = "value." + field + "." + raw;
        return CardWords.has(key) ? coded(raw, Said.of(key)) : of(String.valueOf(raw));
    }

    public static CardValue on(boolean on) {
        return new CardValue(on ? "on" : "off", Said.of(on ? "value.on" : "value.off"), false);
    }

    /** Spring 6칸 cron(KST) — 말로 옮기지 못하는 식은 그대로 선다. */
    public static CardValue cron(String expression) {
        if (expression == null || expression.isBlank()) {
            return NONE;
        }
        Said spoken = CronSaid.of(expression);
        return spoken == null ? new CardValue(expression, Said.data(expression), false) : coded(expression, spoken);
    }

    /**
     * 자바 값 하나를 칸으로. 문자열은 고객의 값으로 읽는다 — 코드 값은 {@link #coded}, 말은 {@link #word} 로 넘긴다.
     */
    public static CardValue of(Object value) {
        if (value == null) {
            return NONE;
        }
        if (value instanceof CardValue v) {
            return v;
        }
        if (value instanceof Said said) {
            return said(said);
        }
        if (value instanceof Boolean on) {
            return on(on);
        }
        if (value instanceof Collection<?> many) {
            List<CardValue> each = many.stream().map(CardValue::of).toList();
            return each.isEmpty() ? NONE : new CardValue(String.join(", ", each.stream().map(v -> String.valueOf(v.raw)).toList()),
                    Said.list(each.stream().map(v -> v.said == null ? Said.of("value.none") : v.said).toList()),
                    each.stream().anyMatch(CardValue::coded));
        }
        String text = String.valueOf(value);
        return text.isEmpty() ? new CardValue("", null, false) : new CardValue(text, Said.data(text), false);
    }

    /** 사람이 읽는 말 — 없는 값이면 「(없음)」이다. */
    public String in(UiLanguage language) {
        return (said == null ? Said.of("value.none") : said).in(language);
    }
}
