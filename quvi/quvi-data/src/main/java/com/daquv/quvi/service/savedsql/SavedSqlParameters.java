package com.daquv.quvi.service.savedsql;

import com.daquv.quvi.dto.savedsql.FormatFieldType;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Saved SQL 의 파라미터 — 쓴 쪽(Data Endpoint 를 만드는 agent, chip SQL 을 고치는 사람)이 SQL 의 {@code {{name}}} 자리와 함께
 * 선언한 것. 선언을 검증해 format field JSON 으로 바꾸고, 호출자에게 보일 JSON Schema 를 낸다. 호출 때 넘어온 값의 검증은 format
 * field 를 치환하는 쪽 한 자리가 한다.
 *
 * <p>값이 SQL 문자열에 끼워지므로 허용 범위가 곧 injection 경계다: 날짜는 형식이 정해진 숫자이고, {@code INTEGER} 는 선언한 범위의
 * 정수이며 자리는 문자열 리터럴 밖이다. {@code STRING_ENUM} 은 저장할 때 정한 목록의 값만, {@code STRING} 은 선언한 길이 이하의 값만
 * 받고 둘 다 문자열 리터럴을 깰 글자를 받지 않으며, 자리는 문자열 리터럴 하나를 통째로 차지한다.
 *
 * <p>함정: 실패 문구는 밖의 LLM 이 읽고 고쳐 다시 부른다 — 무엇이 왜 틀렸는지를 이름과 함께 적는다.
 */
public final class SavedSqlParameters {

    public static final int MAX_PARAMETERS = 10;
    public static final int MAX_VALUES = 500;
    public static final int MAX_VALUE_LENGTH = 100;

    private static final Pattern NAME = Pattern.compile("[A-Za-z][A-Za-z0-9_]{0,39}");
    // FormatFieldResolver 가 읽는 날짜 모양 — 그 자리의 컬럼이 비교하는 자릿수다.
    private static final Pattern DAY = Pattern.compile("\\d{4}-\\d{2}-\\d{2}|\\d{8}");
    private static final Pattern MONTH = Pattern.compile("\\d{4}-\\d{2}|\\d{6}");
    private static final Pattern YEAR = Pattern.compile("\\d{4}");
    // FormatFieldResolver 가 치환하는 자리 — 이름 글자만 받는다.
    private static final Pattern PLACE = Pattern.compile("\\{\\{([A-Za-z0-9_]+)\\}\\}");
    private static final Pattern INTEGER_TEXT = Pattern.compile("-?\\d{1,18}");
    // literalSafe 가 받는 글자를 JSON Schema 로 — 호출자가 보내기 전에 안다.
    private static final String LITERAL_SAFE_PATTERN = "^[^'\\\\\\x00-\\x1f\\x7f]*$";

    // min·max 는 INTEGER, maxLength 는 STRING 만 든다.
    record Parameter(String name, FormatFieldType type, List<String> values, List<String> defaults,
                     Long min, Long max, Integer maxLength) {
        Parameter(String name, FormatFieldType type, List<String> values, List<String> defaults) {
            this(name, type, values, defaults, null, null, null);
        }
    }

    private final List<Parameter> parameters;

    private SavedSqlParameters(List<Parameter> parameters) {
        this.parameters = parameters;
    }

    public static SavedSqlParameters none() {
        return new SavedSqlParameters(List.of());
    }

    public boolean isEmpty() {
        return parameters.isEmpty();
    }

    /**
     * Data Endpoint 를 만드는 쪽의 선언을 그 SQL 에 대해 검증한다. {@code SERVER_RELATIVE} 는 받지 않고, 선언하지 않은 {@code {{…}}} 는
     * 날짜 표현식으로 남는다.
     *
     * @param declared {@code parameters} 인자 그대로 — null 이면 파라미터 없음
     * @throws IllegalArgumentException 선언이 틀렸을 때. 문구는 호출자에게 그대로 간다
     */
    public static SavedSqlParameters parse(ObjectMapper mapper, Object declared, String sql) {
        return parse(mapper, declared, sql, null);
    }

    /**
     * chip SQL 을 고친 사람의 선언을 그 템플릿에 대해 검증한다. {@code SERVER_RELATIVE} 도 받되 이름이 catalog 항목이어야 하고, 템플릿의
     * 자리는 모두 선언돼 있어야 한다 — 선언 없는 자리는 치환되지 않은 채 DB 로 간다.
     *
     * @param catalog {@code SERVER_RELATIVE} 로 쓸 수 있는 이름({@code FormatFieldResolver#getFieldCatalog})
     * @throws IllegalArgumentException 선언이 틀렸을 때. 문구는 화면에 그대로 간다
     */
    public static SavedSqlParameters parseDeclared(ObjectMapper mapper, Object declared, String template,
                                                   Set<String> catalog) {
        SavedSqlParameters parsed = parse(mapper, declared, template, catalog);
        Set<String> keys = new HashSet<>();
        parsed.parameters.forEach(p -> keys.addAll(keysOf(p)));
        Matcher m = PLACE.matcher(template);
        while (m.find()) {
            if (!keys.contains(m.group(1))) {
                throw new IllegalArgumentException(placeholder(m.group(1)) + " is in the SQL but no parameter declares it");
            }
        }
        return parsed;
    }

    // catalog 가 null 이면 Data Endpoint 의 선언이다 — SERVER_RELATIVE 를 받지 않는다.
    private static SavedSqlParameters parse(ObjectMapper mapper, Object declared, String sql, Set<String> catalog) {
        if (declared == null) {
            return none();
        }
        JsonNode root = mapper.valueToTree(declared);
        if (!root.isArray()) {
            throw new IllegalArgumentException("'parameters' must be an array");
        }
        if (root.size() > MAX_PARAMETERS) {
            throw new IllegalArgumentException("at most " + MAX_PARAMETERS + " parameters");
        }
        List<Parameter> out = new ArrayList<>();
        Set<String> names = new HashSet<>();
        Set<String> keys = new HashSet<>();
        for (JsonNode node : root) {
            Parameter p = parameter(node, catalog);
            // 자리만 비교하면 DATE x 와 DATE_RANGE x 가 겹치지 않아 통과하고, 읽을 때 뒤의 것이 앞의 것을 덮어 한쪽 자리가 비게 된다.
            if (!names.add(p.name())) {
                throw new IllegalArgumentException("parameter name '" + p.name() + "' is used twice");
            }
            for (String key : keysOf(p)) {
                if (!keys.add(key)) {
                    throw new IllegalArgumentException("parameter name '" + key + "' is used twice (a DATE_RANGE '"
                            + "x' also takes x_start and x_end)");
                }
                if (!sql.contains(placeholder(key))) {
                    throw new IllegalArgumentException("parameter '" + p.name() + "' is declared but "
                            + placeholder(key) + " is not in the SQL");
                }
            }
            requirePlacement(sql, p);
            out.add(p);
        }
        return new SavedSqlParameters(out);
    }

    /**
     * 밖에서 들어온 저장 모양(번들의 Saved SQL)의 항목마다 type 과 그 값 모양을 검증한다 — 아는 type 밖의 값, 리터럴 하나가 아닌
     * 문자열 자리·리터럴 안의 정수 자리, 맞지 않는 DATE_RANGE 기본값을 거절한다. 선언과 달리 자리와 선언이 맞물리는지는 보지 않는다: Data Endpoint 복사본은
     * 선언 없는 날짜 자리를, 분석 결과는 템플릿이 쓰지 않는 SERVER_RELATIVE 항목을 그대로 저장한다.
     *
     * @throws IllegalArgumentException 어느 파라미터가 왜 틀렸는지 담는다
     */
    public static void requireStoredShape(ObjectMapper mapper, String formatFieldsJson, String template) {
        if (formatFieldsJson == null || formatFieldsJson.isBlank()) {
            return;
        }
        JsonNode stored;
        try {
            stored = mapper.readTree(formatFieldsJson);
        } catch (Exception e) {
            throw new IllegalArgumentException("parameters are not readable JSON");
        }
        // 옛 행은 목록을 {"fields":[…]} 로 감싸 두었다 — 같은 목록으로 읽는다.
        if (stored.isObject() && stored.path("fields").isArray()) {
            stored = stored.get("fields");
        }
        if (!stored.isArray()) {
            throw new IllegalArgumentException("parameters must be an array");
        }
        String sql = template == null ? "" : template;
        for (JsonNode node : stored) {
            JsonNode type = node.get("type");
            // FormatFieldResolver 는 type 이 없거나 SERVER_RELATIVE 인 항목을 읽지 않는다 — 값은 catalog 가 정한다.
            if (type == null || type.isNull() || FormatFieldType.SERVER_RELATIVE.name().equals(type.asText())) {
                continue;
            }
            ObjectNode d = mapper.createObjectNode();
            d.put("name", node.path("fieldName").asText(node.path("name").asText(null)));
            d.put("type", type.asText());
            String original = node.path("originalValue").asText(null);
            if (FormatFieldType.DATE_RANGE.name().equals(type.asText()) && original != null) {
                try {
                    d.set("default", mapper.readTree(original));
                } catch (Exception e) {
                    d.put("default", original);
                }
            } else {
                d.put("default", original);
            }
            for (String bound : List.of("values", "min", "max", "maxLength")) {
                if (node.has(bound)) {
                    d.set(bound, node.get(bound));
                }
            }
            Parameter p = parameter(d, null);
            requirePlacement(sql, p);
        }
    }

    /** 저장 SQL 의 format field 로 읽힌 것 — 다시 검증하지 않는다(저장할 때 검증했다). */
    public static SavedSqlParameters fromFormatFields(ObjectMapper mapper, String formatFieldsJson) {
        if (formatFieldsJson == null || formatFieldsJson.isBlank()) {
            return none();
        }
        List<Parameter> out = new ArrayList<>();
        try {
            for (JsonNode node : mapper.readTree(formatFieldsJson)) {
                FormatFieldType type = FormatFieldType.valueOf(node.path("type").asText());
                List<String> values = new ArrayList<>();
                node.path("values").forEach(v -> values.add(v.asText()));
                String original = node.path("originalValue").asText();
                List<String> defaults = type == FormatFieldType.DATE_RANGE
                        ? textsOf(mapper.readTree(original)) : List.of(original);
                out.add(new Parameter(node.path("fieldName").asText(), type, values, defaults,
                        node.hasNonNull("min") ? node.get("min").asLong() : null,
                        node.hasNonNull("max") ? node.get("max").asLong() : null,
                        node.hasNonNull("maxLength") ? node.get("maxLength").asInt() : null));
            }
        } catch (Exception e) {
            throw new IllegalStateException("stored parameters are unreadable: " + e.getMessage(), e);
        }
        return new SavedSqlParameters(out);
    }

    /** {@code FormatFieldResolver} 가 읽는 모양 — 기본값은 원래 literal 자리다. */
    public String formatFieldsJson(ObjectMapper mapper) {
        ArrayNode fields = mapper.createArrayNode();
        for (Parameter p : parameters) {
            ObjectNode f = fields.addObject();
            f.put("fieldName", p.name());
            f.put("type", p.type().name());
            if (p.type() == FormatFieldType.DATE_RANGE) {
                ArrayNode pair = mapper.createArrayNode();
                p.defaults().forEach(pair::add);
                f.put("originalValue", pair.toString());
            } else if (p.type() == FormatFieldType.SERVER_RELATIVE) {
                // 서버가 매번 catalog 로 계산하므로 기본값이 없다 — resolver 는 이 항목을 읽지 않는다.
                f.put("originalValue", "");
            } else {
                f.put("originalValue", p.defaults().get(0));
            }
            if (p.type() == FormatFieldType.STRING_ENUM) {
                ArrayNode values = f.putArray("values");
                p.values().forEach(values::add);
            } else if (p.type() == FormatFieldType.INTEGER) {
                f.put("min", p.min());
                f.put("max", p.max());
            } else if (p.type() == FormatFieldType.STRING) {
                f.put("maxLength", p.maxLength());
            }
        }
        return fields.toString();
    }

    /**
     * 선언 그대로 — {@link #parse} 가 받는 모양이라 다른 배포에서 같은 endpoint 를 다시 만들 수 있다. 함정: {@link #schema} 로는 다시
     * 만들 수 없다 — 날짜의 기본값을 yyyy-MM-dd 로 내므로 그 자리의 컬럼이 비교하는 자릿수(yyyyMM 등)를 잃는다.
     */
    public ArrayNode declarations(ObjectMapper mapper) {
        ArrayNode out = mapper.createArrayNode();
        for (Parameter p : parameters) {
            if (p.type() == FormatFieldType.SERVER_RELATIVE) {
                continue;
            }
            ObjectNode d = out.addObject();
            d.put("name", p.name());
            d.put("type", p.type().name());
            switch (p.type()) {
                case DATE_RANGE -> {
                    ArrayNode pair = d.putArray("default");
                    p.defaults().forEach(pair::add);
                }
                case INTEGER -> {
                    d.put("default", Long.parseLong(p.defaults().get(0)));
                    d.put("min", p.min());
                    d.put("max", p.max());
                }
                case STRING_ENUM -> {
                    d.put("default", p.defaults().get(0));
                    ArrayNode values = d.putArray("values");
                    p.values().forEach(values::add);
                }
                case STRING -> {
                    d.put("default", p.defaults().get(0));
                    d.put("maxLength", p.maxLength());
                }
                default -> d.put("default", p.defaults().get(0));
            }
        }
        return out;
    }

    /** CallDataEndpoint 의 {@code params} 가 따를 JSON Schema. 날짜는 언제나 yyyy-MM-dd 로 받는다. */
    public ObjectNode schema(ObjectMapper mapper) {
        ObjectNode schema = mapper.createObjectNode();
        schema.put("type", "object");
        ObjectNode props = schema.putObject("properties");
        for (Parameter p : parameters) {
            switch (p.type()) {
                case STRING_ENUM -> {
                    ObjectNode prop = props.putObject(p.name());
                    prop.put("type", "string");
                    ArrayNode values = prop.putArray("enum");
                    p.values().forEach(values::add);
                    prop.put("default", p.defaults().get(0));
                }
                case INTEGER -> {
                    ObjectNode prop = props.putObject(p.name());
                    prop.put("type", "integer");
                    prop.put("minimum", p.min());
                    prop.put("maximum", p.max());
                    prop.put("default", Long.parseLong(p.defaults().get(0)));
                }
                case STRING -> {
                    ObjectNode prop = props.putObject(p.name());
                    prop.put("type", "string");
                    prop.put("maxLength", p.maxLength());
                    prop.put("pattern", LITERAL_SAFE_PATTERN);
                    prop.put("default", p.defaults().get(0));
                }
                case DATE -> dateProp(props.putObject(p.name()), p.defaults().get(0), "");
                case DATE_RANGE -> {
                    dateProp(props.putObject(RangeKey.startOf(p.name())), p.defaults().get(0),
                            "Give it together with " + RangeKey.endOf(p.name()) + ". ");
                    dateProp(props.putObject(RangeKey.endOf(p.name())), p.defaults().get(1),
                            "Give it together with " + RangeKey.startOf(p.name()) + "; not before it. ");
                }
                default -> throw new IllegalStateException("not an endpoint parameter type: " + p.type());
            }
        }
        schema.put("additionalProperties", false);
        return schema;
    }

    /**
     * 호출의 {@code params} — 이름 → 문자열. 이름과 값의 검증은 치환하는 쪽이 한다.
     *
     * @throws IllegalArgumentException 객체가 아니거나 값이 문자열·숫자가 아닐 때
     */
    public static Map<String, String> overrides(ObjectMapper mapper, Object params) {
        if (params == null) {
            return Map.of();
        }
        JsonNode root = mapper.valueToTree(params);
        if (!root.isObject()) {
            throw new IllegalArgumentException("'params' must be an object of parameter name to value");
        }
        Map<String, String> out = new LinkedHashMap<>();
        root.fields().forEachRemaining(e -> {
            JsonNode v = e.getValue();
            if (!v.isTextual() && !v.isNumber()) {
                throw new IllegalArgumentException("params." + e.getKey() + " must be a string");
            }
            out.put(e.getKey(), v.asText());
        });
        return out;
    }

    private static Parameter parameter(JsonNode node, Set<String> catalog) {
        String name = node.path("name").asText(null);
        if (name == null || !NAME.matcher(name).matches()) {
            throw new IllegalArgumentException("parameter name '" + name + "' must start with a letter and use "
                    + "only letters, digits and _ (at most 40)");
        }
        FormatFieldType type;
        try {
            type = FormatFieldType.valueOf(node.path("type").asText(""));
        } catch (IllegalArgumentException e) {
            type = null;
        }
        if (type == FormatFieldType.SERVER_RELATIVE && catalog != null) {
            if (!catalog.contains(name)) {
                throw new IllegalArgumentException("parameter '" + name + "': a SERVER_RELATIVE name must be one of the "
                        + "server's relative dates (today, yesterday, this_month_start, …)");
            }
            return new Parameter(name, type, List.of(), List.of());
        }
        if (type == null || type == FormatFieldType.SERVER_RELATIVE) {
            throw new IllegalArgumentException("parameter '" + name + "': type must be DATE, DATE_RANGE, STRING_ENUM, "
                    + "INTEGER or STRING");
        }
        JsonNode def = node.get("default");
        return switch (type) {
            case DATE -> new Parameter(name, type, List.of(), List.of(dateDefault(name, def)));
            case DATE_RANGE -> rangeParameter(name, def);
            case STRING_ENUM -> enumParameter(name, node.get("values"), def);
            case INTEGER -> integerParameter(name, node.get("min"), node.get("max"), def);
            case STRING -> stringParameter(name, node.get("maxLength"), def);
            default -> throw new IllegalStateException(type.name());
        };
    }

    private static Parameter integerParameter(String name, JsonNode min, JsonNode max, JsonNode def) {
        Long low = integerOf(min);
        Long high = integerOf(max);
        if (low == null || high == null || low > high) {
            throw new IllegalArgumentException("parameter '" + name + "': an INTEGER declares whole numbers `min` and "
                    + "`max`, min not above max");
        }
        Long chosen = integerOf(def);
        if (chosen == null || chosen < low || chosen > high) {
            throw new IllegalArgumentException("parameter '" + name + "': default must be a whole number from " + low
                    + " to " + high);
        }
        return new Parameter(name, FormatFieldType.INTEGER, List.of(), List.of(String.valueOf(chosen)), low, high, null);
    }

    private static Parameter stringParameter(String name, JsonNode maxLength, JsonNode def) {
        if (maxLength == null || !maxLength.isIntegralNumber() || maxLength.asLong() < 1
                || maxLength.asLong() > MAX_VALUE_LENGTH) {
            throw new IllegalArgumentException("parameter '" + name + "': a STRING declares `maxLength`, a whole number "
                    + "from 1 to " + MAX_VALUE_LENGTH);
        }
        int limit = maxLength.asInt();
        String chosen = def == null || !(def.isTextual() || def.isNumber()) ? null : def.asText();
        if (chosen == null || chosen.length() > limit) {
            throw new IllegalArgumentException("parameter '" + name + "': default must be a string of at most " + limit
                    + " characters");
        }
        if (!literalSafe(chosen)) {
            throw new IllegalArgumentException("parameter '" + name + "': default '" + chosen + "' has a quote, a "
                    + "backslash or a control character, which cannot go into the SQL");
        }
        return new Parameter(name, FormatFieldType.STRING, List.of(), List.of(chosen), null, null, limit);
    }

    /** 정수로 읽히는 값 — JSON 정수, 또는 부호와 숫자만 쓴 글자. 그 밖은 null. */
    public static Long integerOf(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isIntegralNumber()) {
            return node.canConvertToLong() ? node.asLong() : null;
        }
        return node.isTextual() ? integerOf(node.asText()) : null;
    }

    /** 정수로 읽히는 글자 — 부호(-)와 숫자 18자리까지. 그 밖(소수·공백·+·지수)은 null. */
    public static Long integerOf(String text) {
        return text != null && INTEGER_TEXT.matcher(text).matches() ? Long.parseLong(text) : null;
    }

    private static Parameter rangeParameter(String name, JsonNode def) {
        if (def == null || !def.isArray() || def.size() != 2) {
            throw new IllegalArgumentException("parameter '" + name + "': default must be [start, end]");
        }
        String start = dateDefault(name, def.get(0));
        String end = dateDefault(name, def.get(1));
        if (parsesAsDate(start).isAfter(parsesAsDate(end))) {
            throw new IllegalArgumentException("parameter '" + name + "': default start " + start + " is after end " + end);
        }
        return new Parameter(name, FormatFieldType.DATE_RANGE, List.of(), List.of(start, end));
    }

    private static Parameter enumParameter(String name, JsonNode values, JsonNode def) {
        if (values == null || !values.isArray() || values.isEmpty() || values.size() > MAX_VALUES) {
            throw new IllegalArgumentException("parameter '" + name + "': values must list 1 to " + MAX_VALUES + " values");
        }
        Set<String> seen = new LinkedHashSet<>();
        for (JsonNode v : values) {
            String value = v.isTextual() || v.isNumber() ? v.asText() : null;
            if (value == null || value.isEmpty() || value.length() > MAX_VALUE_LENGTH) {
                throw new IllegalArgumentException("parameter '" + name + "': every value must be a string of 1 to "
                        + MAX_VALUE_LENGTH + " characters");
            }
            if (!literalSafe(value)) {
                throw new IllegalArgumentException("parameter '" + name + "': value '" + value + "' has a quote, a "
                        + "backslash or a control character, which cannot go into the SQL");
            }
            if (!seen.add(value)) {
                throw new IllegalArgumentException("parameter '" + name + "': value '" + value + "' is listed twice");
            }
        }
        String chosen = def == null || def.isNull() ? null : def.asText();
        if (chosen == null || !seen.contains(chosen)) {
            throw new IllegalArgumentException("parameter '" + name + "': default must be one of its values");
        }
        return new Parameter(name, FormatFieldType.STRING_ENUM, List.copyOf(seen), List.of(chosen));
    }

    private static String dateDefault(String name, JsonNode def) {
        String value = def == null || def.isNull() ? null : def.asText();
        if (value == null || !(DAY.matcher(value).matches() || MONTH.matcher(value).matches()
                || YEAR.matcher(value).matches()) || parsesAsDate(value) == null) {
            throw new IllegalArgumentException("parameter '" + name + "': default '" + value + "' must be a date "
                    + "written the way the column compares it — yyyy-MM-dd, yyyyMMdd, yyyy-MM, yyyyMM or yyyy");
        }
        return value;
    }

    private static LocalDate parsesAsDate(String value) {
        String digits = value.replace("-", "");
        try {
            return switch (digits.length()) {
                case 8 -> LocalDate.of(Integer.parseInt(digits.substring(0, 4)), Integer.parseInt(digits.substring(4, 6)),
                        Integer.parseInt(digits.substring(6, 8)));
                case 6 -> YearMonth.of(Integer.parseInt(digits.substring(0, 4)), Integer.parseInt(digits.substring(4, 6)))
                        .atDay(1);
                case 4 -> LocalDate.of(Integer.parseInt(digits), 1, 1);
                default -> null;
            };
        } catch (DateTimeException | NumberFormatException e) {
            return null;
        }
    }

    // 호출자는 언제나 yyyy-MM-dd 를 보내고, 서버가 그 자리의 자릿수로 바꿔 끼운다.
    private static void dateProp(ObjectNode prop, String stored, String extra) {
        prop.put("type", "string");
        prop.put("format", "date");
        prop.put("default", parsesAsDate(stored).toString());
        String shape = switch (stored.replace("-", "").length()) {
            case 6 -> "The column holds a month, so any day of the month selects it. ";
            case 4 -> "The column holds a year, so any day of the year selects it. ";
            default -> "";
        };
        prop.put("description", ("yyyy-MM-dd. " + shape + extra).trim());
    }

    private static List<String> keysOf(Parameter p) {
        return p.type() == FormatFieldType.DATE_RANGE
                ? List.of(RangeKey.startOf(p.name()), RangeKey.endOf(p.name())) : List.of(p.name());
    }

    private static String placeholder(String key) {
        return "{{" + key + "}}";
    }

    // 문자열 값(STRING_ENUM·STRING)은 리터럴 하나를 통째로 차지하는 자리에만, 정수는 리터럴 밖 자리에만 선다.
    private static void requirePlacement(String sql, Parameter p) {
        switch (p.type()) {
            case STRING_ENUM, STRING -> requireQuoted(sql, p.name(), p.type());
            case INTEGER -> requireUnquoted(sql, p.name());
            default -> { }
        }
    }

    // 리터럴 안의 정수 자리는 음수를 괄호로 감싸 쓰면 '(-5)' 라는 다른 글자가 된다 — 숫자 자리로만 받는다.
    private static void requireUnquoted(String sql, String name) {
        String token = placeholder(name);
        List<Map<Integer, Integer>> readings = List.of(literalBodies(sql, false), literalBodies(sql, true));
        Matcher m = Pattern.compile(Pattern.quote(token)).matcher(sql);
        while (m.find()) {
            for (Map<Integer, Integer> bodies : readings) {
                for (Map.Entry<Integer, Integer> body : bodies.entrySet()) {
                    if (m.start() >= body.getKey() && m.start() < body.getValue()) {
                        throw new IllegalArgumentException("INTEGER parameter '" + name + "' must sit outside quotes in"
                                + " the SQL, as a number: " + token);
                    }
                }
            }
        }
    }

    // 자리가 따옴표 밖이면 값이 SQL 문법으로 읽힌다 — 목록의 값이 안전해도 숫자·식별자 자리에 서면 문장의 뜻이 바뀐다.
    // 바로 옆 글자만 보면 안 된다: ''{{x}}'' 는 양옆이 ' 지만 빈 리터럴 둘 사이라 자리가 리터럴 밖이다. 그래서 SQL 을 읽어
    // 자리가 문자열 리터럴 하나를 통째로 차지하는지 본다. \ 가 따옴표를 묶는지는 DBMS 마다 달라 두 읽기 모두에서 그래야 받는다.
    private static void requireQuoted(String sql, String name, FormatFieldType type) {
        String token = placeholder(name);
        Map<Integer, Integer> plain = literalBodies(sql, false);
        Map<Integer, Integer> backslash = literalBodies(sql, true);
        Matcher m = Pattern.compile(Pattern.quote(token)).matcher(sql);
        while (m.find()) {
            Integer end = m.end();
            if (!end.equals(plain.get(m.start())) || !end.equals(backslash.get(m.start()))) {
                throw new IllegalArgumentException(type.name() + " parameter '" + name + "' must sit inside quotes in the "
                        + "SQL as a string literal of its own: '" + token + "'");
            }
        }
    }

    // 닫힌 홑따옴표 리터럴마다 안쪽의 시작 → 끝(닫는 따옴표 자리). 주석과 큰따옴표 안의 ' 는 리터럴을 열지 않는다.
    private static Map<Integer, Integer> literalBodies(String sql, boolean backslashEscapes) {
        Map<Integer, Integer> bodies = new HashMap<>();
        int n = sql.length();
        int i = 0;
        while (i < n) {
            char c = sql.charAt(i);
            if (c == '-' && sql.startsWith("-", i + 1)) {
                int newline = sql.indexOf('\n', i);
                i = newline < 0 ? n : newline + 1;
            } else if (c == '/' && sql.startsWith("*", i + 1)) {
                int close = sql.indexOf("*/", i + 2);
                i = close < 0 ? n : close + 2;
            } else if (c == '\'' || c == '"') {
                int close = closingQuote(sql, i, backslashEscapes);
                if (c == '\'' && close < n) {
                    bodies.put(i + 1, close);
                }
                i = close + 1;
            } else {
                i++;
            }
        }
        return bodies;
    }

    // 같은 따옴표 두 개는 따옴표 글자다. 닫히지 않았으면 문자열 길이.
    private static int closingQuote(String sql, int open, boolean backslashEscapes) {
        char quote = sql.charAt(open);
        int i = open + 1;
        while (i < sql.length()) {
            char c = sql.charAt(i);
            if (backslashEscapes && c == '\\') {
                i += 2;
            } else if (c == quote && i + 1 < sql.length() && sql.charAt(i + 1) == quote) {
                i += 2;
            } else if (c == quote) {
                return i;
            } else {
                i++;
            }
        }
        return sql.length();
    }

    /** 문자열 값이 리터럴을 깨지 않는가 — 따옴표·백슬래시·제어문자가 없다. 호출 때 넘어온 값의 검증도 이것을 쓴다. */
    public static boolean literalSafe(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\'' || c == '\\' || c < 0x20 || c == 0x7f) {
                return false;
            }
        }
        return true;
    }

    private static List<String> textsOf(JsonNode array) {
        List<String> out = new ArrayList<>();
        array.forEach(v -> out.add(v.asText()));
        return out;
    }
}
