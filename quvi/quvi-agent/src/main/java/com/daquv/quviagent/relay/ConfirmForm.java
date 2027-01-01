package com.daquv.quviagent.relay;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * 서버가 승인·거절보다 많은 것을 물을 때 사람이 확인 카드에서 채우는 칸 — form elicitation 의 {@code requestedSchema} 에서 승인의
 * {@code choice} 를 뺀 칸이다. 칸 하나가 글·수·참거짓 하나일 때만 카드에 선다. 사람의 답은 같은 틀로 따져 받는다.
 *
 * <p>트랩: 카드에 싣는 틀은 서버가 쓴 것 가운데 아래 낱말만 옮긴다 — 서버가 쓴 다른 낱말이 화면에 닿지 않게.
 */
final class ConfirmForm {

    static final String CHOICE = "choice";
    /**
     * form 칸이 있는 카드의 확인 id 의 머리 — 어느 프로세스에서든 이 카드의 승인이 그 값을 들고 와야 하고, 값은 카드를 낸 프로세스에서만
     * 받는다는 것을 id 만으로 안다(DB 의 줄에는 틀도 값도 없다).
     */
    static final String PREFIX = "conf-form-";

    static boolean asks(String confirmationId) {
        return confirmationId != null && confirmationId.startsWith(PREFIX);
    }
    // 표시와 메모리의 한도일 뿐 정책이 아니다.
    static final int MAX_FIELDS = 16;
    static final int MAX_VALUES = 200;
    static final int MAX_STRING = 2000;
    // 칸과 보기의 글은 자르지 않는다 — 누르는 것이 무엇인지 말하는 글이다. 이보다 길면 그 틀로는 묻지 않는다.
    private static final int MAX_TEXT = 10_000;

    private static final Set<String> TYPES = Set.of("string", "number", "integer", "boolean");
    private static final List<String> WORDS = List.of("title", "description", "format", "pattern",
            // 데스크톱 앱의 선택 창 이름 — 카드가 아는 이름일 때만 그 창을 여는 단추가 선다.
            "x-quring-picker");
    /** 보기 하나가 되돌리기 어렵다는 서버의 표시 — 카드가 누르기 전부터 위험 색으로 그린다. */
    private static final String DANGER = "x-quring-danger";
    private static final List<String> BOUNDS = List.of("minLength", "maxLength", "minimum", "maximum");

    private ConfirmForm() {
    }

    /**
     * 카드에 세울 틀 — {@code properties}(choice 를 뺀 칸)와 {@code required}. 칸이 없거나, 카드가 그리지 못하는 칸(글·수·참거짓
     * 하나가 아닌 것)이 하나라도 있으면 비어 있다.
     */
    static Optional<Map<String, Object>> of(Map<String, Object> requestedSchema) {
        if (!(requestedSchema.get("properties") instanceof Map<?, ?> properties)) {
            return Optional.empty();
        }
        Map<String, Object> fields = new LinkedHashMap<>();
        for (Map.Entry<?, ?> e : properties.entrySet()) {
            String name = String.valueOf(e.getKey());
            if (CHOICE.equals(name)) {
                continue;
            }
            Map<String, Object> field = field(e.getValue());
            if (field == null || fields.size() >= MAX_FIELDS) {
                return Optional.empty();
            }
            fields.put(name, field);
        }
        if (fields.isEmpty()) {
            return Optional.empty();
        }
        List<String> required = new ArrayList<>();
        if (requestedSchema.get("required") instanceof List<?> names) {
            names.stream().map(String::valueOf).filter(fields::containsKey).forEach(required::add);
        }
        Map<String, Object> form = new LinkedHashMap<>();
        form.put("properties", fields);
        form.put("required", required);
        return Optional.of(form);
    }

    /**
     * 사람의 답을 틀로 따진다 — 틀의 칸만 싣고, 빈 글인 선택 칸은 뺀다.
     *
     * @return 받은 값. 꼭 채울 칸이 비었거나 칸 하나라도 그 틀에 맞지 않으면 null
     */
    static Map<String, Object> answer(Map<String, Object> form, Map<String, Object> content) {
        Map<?, ?> fields = form.get("properties") instanceof Map<?, ?> m ? m : Map.of();
        List<?> required = form.get("required") instanceof List<?> l ? l : List.of();
        Map<String, Object> given = content == null ? Map.of() : content;
        Map<String, Object> taken = new LinkedHashMap<>();
        for (Map.Entry<?, ?> e : fields.entrySet()) {
            String name = String.valueOf(e.getKey());
            Object value = given.get(name);
            if (value instanceof String s && s.isBlank()) {
                value = null;
            }
            if (value == null) {
                if (required.contains(name)) {
                    return null;
                }
                continue;
            }
            if (!fits((Map<?, ?>) e.getValue(), value)) {
                return null;
            }
            taken.put(name, value instanceof String s ? s.strip() : value);
        }
        return taken;
    }

    private static boolean fits(Map<?, ?> field, Object value) {
        return switch (String.valueOf(field.get("type"))) {
            case "string" -> value instanceof String s && fitsString(field, s.strip());
            case "boolean" -> value instanceof Boolean;
            case "integer" -> value instanceof Number n && isWhole(n) && inRange(field, n);
            case "number" -> value instanceof Number n && inRange(field, n);
            default -> false;
        };
    }

    private static boolean fitsString(Map<?, ?> field, String s) {
        int max = field.get("maxLength") instanceof Number n ? Math.min(n.intValue(), MAX_STRING) : MAX_STRING;
        if (s.length() > max || field.get("minLength") instanceof Number n && s.length() < n.intValue()) {
            return false;
        }
        List<String> allowed = values(field);
        if (!allowed.isEmpty() && !allowed.contains(s)) {
            return false;
        }
        if (field.get("pattern") instanceof String pattern) {
            try {
                return Pattern.compile(pattern).matcher(s).find();
            } catch (PatternSyntaxException e) {
                // 이 쪽이 읽지 못하는 꼴은 서버가 다시 따진다.
                return true;
            }
        }
        return true;
    }

    /** 칸이 받는 값 — {@code enum} 이나 {@code oneOf} 의 {@code const}. 없으면 빈 목록(아무 글이나). */
    static List<String> values(Map<?, ?> field) {
        List<String> out = new ArrayList<>();
        if (field.get("enum") instanceof List<?> values) {
            values.forEach(v -> out.add(String.valueOf(v)));
        } else if (field.get("oneOf") instanceof List<?> options) {
            for (Object o : options) {
                if (o instanceof Map<?, ?> option && option.get("const") != null) {
                    out.add(String.valueOf(option.get("const")));
                }
            }
        }
        return out;
    }

    private static boolean isWhole(Number n) {
        try {
            return new BigDecimal(n.toString()).stripTrailingZeros().scale() <= 0;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private static boolean inRange(Map<?, ?> field, Number n) {
        double v = n.doubleValue();
        return !(field.get("minimum") instanceof Number min && v < min.doubleValue())
                && !(field.get("maximum") instanceof Number max && v > max.doubleValue());
    }

    // 카드가 그리는 칸 — 글(보기 목록이 있으면 그 가운데 하나)·수·참거짓 하나. 그 밖이면 null.
    private static Map<String, Object> field(Object raw) {
        if (!(raw instanceof Map<?, ?> f) || !TYPES.contains(String.valueOf(f.get("type")))) {
            return null;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("type", String.valueOf(f.get("type")));
        for (String word : WORDS) {
            if (f.get(word) instanceof String s && !s.isBlank()) {
                if (s.length() > MAX_TEXT) {
                    return null;
                }
                out.put(word, s);
            }
        }
        for (String bound : BOUNDS) {
            if (f.get(bound) instanceof Number n) {
                out.put(bound, n);
            }
        }
        Object fallback = f.get("default");
        if (fallback instanceof String || fallback instanceof Number || fallback instanceof Boolean) {
            out.put("default", fallback);
        }
        if (f.get("enum") instanceof List<?> values) {
            if (values.isEmpty() || values.size() > MAX_VALUES) {
                return null;
            }
            out.put("enum", values.stream().map(String::valueOf).toList());
            if (f.get("enumNames") instanceof List<?> names && names.size() == values.size()) {
                out.put("enumNames", names.stream().map(String::valueOf).toList());
            }
        } else if (f.get("oneOf") instanceof List<?> options) {
            List<Map<String, Object>> kept = new ArrayList<>();
            for (Object o : options) {
                if (!(o instanceof Map<?, ?> option) || option.get("const") == null) {
                    return null;
                }
                Map<String, Object> one = new LinkedHashMap<>();
                one.put("const", String.valueOf(option.get("const")));
                for (String word : List.of("title", "description")) {
                    if (option.get(word) instanceof String s && !s.isBlank()) {
                        if (s.length() > MAX_TEXT) {
                            return null;
                        }
                        one.put(word, s);
                    }
                }
                if (Boolean.TRUE.equals(option.get(DANGER))) {
                    one.put(DANGER, true);
                }
                kept.add(one);
            }
            if (kept.isEmpty() || kept.size() > MAX_VALUES) {
                return null;
            }
            out.put("oneOf", kept);
        }
        return out;
    }
}
