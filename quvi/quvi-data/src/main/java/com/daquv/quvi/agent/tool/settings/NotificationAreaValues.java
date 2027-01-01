package com.daquv.quvi.agent.tool.settings;

import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.util.ProductZone;

import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/** 설정 영역들이 함께 쓰는 칸 읽기와 카드 표기 — 틀린 형은 그 칸 이름으로 거절한다. */
final class NotificationAreaValues {

    private static final DateTimeFormatter MINUTE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private NotificationAreaValues() {
    }

    /** @return 없으면 null. 빈 글자는 빈 글자 그대로 — 지우는 뜻이다 */
    static String text(SettingEdit edit, String field) {
        Object v = edit.value(field);
        if (v == null) {
            return null;
        }
        if (!(v instanceof String s)) {
            throw SettingRefusal.invalid(field + " is a string");
        }
        return s;
    }

    /** @return 없거나 null 이면 빈 목록 */
    static List<String> strings(SettingEdit edit, String field) {
        Object v = edit.value(field);
        if (v == null) {
            return List.of();
        }
        if (!(v instanceof List<?> list) || list.stream().anyMatch(o -> !(o instanceof String))) {
            throw SettingRefusal.invalid(field + " is an array of strings");
        }
        List<String> out = new ArrayList<>();
        for (Object o : list) {
            String s = ((String) o).strip();
            if (!s.isEmpty() && !out.contains(s)) {
                out.add(s);
            }
        }
        return out;
    }

    static Boolean bool(SettingEdit edit, String field) {
        Object v = edit.value(field);
        if (v == null) {
            return null;
        }
        if (!(v instanceof Boolean b)) {
            throw SettingRefusal.invalid(field + " is true or false");
        }
        return b;
    }

    static Long number(SettingEdit edit, String field) {
        Object v = edit.value(field);
        if (v == null) {
            return null;
        }
        if (v instanceof Number n && n.doubleValue() == Math.rint(n.doubleValue())) {
            return n.longValue();
        }
        if (v instanceof String s && s.strip().matches("-?\\d{1,18}")) {
            return Long.parseLong(s.strip());
        }
        throw SettingRefusal.invalid(field + " is an integer");
    }

    // 목록은 줄이지 않고 다 싣는다 — 누가 받는가가 바뀌는 카드라 사람이 전부 보고 눌러야 한다.
    static void change(List<ConfirmRequiredData.Change> out, String field, Object from, Object to) {
        change(out, field, item(field), from, to);
    }

    /** 칸의 이름 — {@code item.<field>}. */
    static Said item(String field) {
        String key = "item." + field;
        return Said.of(key);
    }

    /** @param name 그 영역에서 {@code item.<field>} 와 다르게 읽히는 칸의 이름 */
    static void change(List<ConfirmRequiredData.Change> out, String field, Said name, Object from, Object to) {
        if (!same(from, to)) {
            out.add(ConfirmRequiredData.Change.named(field, name, from, to));
        }
    }

    /** 저장된 값으로 견준다 — 없는 칸(null)과 빈 칸은 같은 값이다. */
    static boolean same(Object from, Object to) {
        return raw(from).equals(raw(to));
    }

    /** 비운 것에 뜻이 있는 칸 — 비었으면 그 뜻의 말로. */
    static Object orWord(Object value, String key) {
        return raw(value).isEmpty() ? CardValue.word(key) : value;
    }

    /** 단위가 붙어야 읽히는 수 — 문장의 자리는 {@code {n}} 이다. */
    static CardValue counted(Object number, String key) {
        return number == null ? CardValue.NONE
                : new CardValue(String.valueOf(number), Said.of(key, "n", number), false);
    }

    static List<CardValue> codes(String field, Collection<?> values) {
        return values == null ? List.of() : values.stream().map(v -> CardValue.code(field, v)).toList();
    }

    static String kst(Instant at) {
        return at == null ? "" : MINUTE.format(at.atZone(ProductZone.ZONE)) + " (KST)";
    }

    private static String raw(Object value) {
        String raw = CardValue.of(value).raw();
        return raw == null ? "" : raw;
    }

    static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
