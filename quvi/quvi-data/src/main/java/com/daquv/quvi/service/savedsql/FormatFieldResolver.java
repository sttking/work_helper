package com.daquv.quvi.service.savedsql;

import com.daquv.quvi.dto.savedsql.FormatFieldDefinition;
import com.daquv.quvi.dto.savedsql.FormatFieldType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.util.DateExpressionEvaluator;
import com.daquv.quvi.util.ProductZone;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Slf4j
@Component
public class FormatFieldResolver {

    private static final ZoneId ZONE_SEOUL = ProductZone.ZONE;
    private static final Pattern FIELD_PATTERN = Pattern.compile("\\{\\{(\\w+?)}}");
    // STRICT: 기본(SMART) 해석은 2024-02-30 을 02-29 로 당겨 예외 없이 통과시킨다. override 검증이 그런 날짜를 거절해야 한다.
    private static final DateTimeFormatter FMT_DASH =
            DateTimeFormatter.ofPattern("uuuu-MM-dd").withResolverStyle(ResolverStyle.STRICT);
    private static final DateTimeFormatter FMT_DAY_COMPACT = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final DateTimeFormatter FMT_MONTH_COMPACT = DateTimeFormatter.ofPattern("yyyyMM");
    private static final DateTimeFormatter FMT_MONTH_DASH = DateTimeFormatter.ofPattern("yyyy-MM");
    private static final Pattern ISO_DATE = Pattern.compile("\\d{4}-\\d{2}-\\d{2}");

    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Autowired
    public FormatFieldResolver(ObjectMapper objectMapper) {
        this(objectMapper, Clock.system(ZONE_SEOUL));
    }

    FormatFieldResolver(ObjectMapper objectMapper, Clock clock) {
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    // legacy 호환: 모든 placeholder를 server-relative catalog로만 해석.
    public String resolve(String sqlTemplate) {
        return resolve(sqlTemplate, null, null);
    }

    public String resolve(String sqlTemplate, String formatFieldsJson, Map<String, String> overrides) {
        if (sqlTemplate == null || sqlTemplate.isBlank()) return sqlTemplate;

        Map<String, UserFieldEntry> userFields = parseUserFields(formatFieldsJson);
        Map<String, String> validatedOverrides = validateOverrides(userFields, overrides);
        Map<String, String[]> serverFieldValues = buildFieldValues();

        Matcher matcher = FIELD_PATTERN.matcher(sqlTemplate);
        StringBuilder sb = new StringBuilder();
        while (matcher.find()) {
            String placeholderName = matcher.group(1);
            String replacement = resolvePlaceholder(
                    placeholderName, userFields, validatedOverrides, serverFieldValues);
            if (replacement != null) {
                matcher.appendReplacement(sb, Matcher.quoteReplacement(replacement));
            }
        }
        matcher.appendTail(sb);
        return sb.toString();
    }

    private String resolvePlaceholder(String placeholderName,
                                      Map<String, UserFieldEntry> userFields,
                                      Map<String, String> validatedOverrides,
                                      Map<String, String[]> serverFieldValues) {
        // 1) DATE: placeholder name == fieldName
        UserFieldEntry direct = userFields.get(placeholderName);
        if (direct != null && direct.type() == FormatFieldType.DATE) {
            String overridden = validatedOverrides.get(placeholderName);
            return overridden != null ? inShapeOf(direct.originalValue(), overridden) : direct.originalValue();
        }
        if (direct != null && (direct.type() == FormatFieldType.STRING_ENUM || direct.type() == FormatFieldType.STRING)) {
            String overridden = validatedOverrides.get(placeholderName);
            return overridden != null ? overridden : direct.originalValue();
        }
        if (direct != null && direct.type() == FormatFieldType.INTEGER) {
            String overridden = validatedOverrides.get(placeholderName);
            return integerLiteral(Long.parseLong(overridden != null ? overridden : direct.originalValue()));
        }

        // 2) DATE_RANGE: placeholder name == "<group>_start" or "<group>_end"
        RangeKey rangeKey = RangeKey.of(placeholderName).orElse(null);
        UserFieldEntry group = rangeKey == null ? null : userFields.get(rangeKey.group());
        if (group != null && group.type() == FormatFieldType.DATE_RANGE) {
            String original = rangeKey.start() ? group.rangeStart() : group.rangeEnd();
            String overridden = validatedOverrides.get(placeholderName);
            return overridden != null ? inShapeOf(original, overridden) : original;
        }

        // 3) SERVER_RELATIVE catalog
        String[] values = serverFieldValues.get(placeholderName);
        if (values != null) return values[0]; // compact form
        if (placeholderName.endsWith("_dash")) {
            String baseField = placeholderName.substring(0, placeholderName.length() - "_dash".length());
            String[] baseValues = serverFieldValues.get(baseField);
            if (baseValues != null) return baseValues[1]; // dash form
        }
        return null;
    }

    // SERVER_RELATIVE entries는 catalog enum과 중복이라 무시 (catalog가 단일 진실).
    private Map<String, UserFieldEntry> parseUserFields(String formatFieldsJson) {
        if (formatFieldsJson == null || formatFieldsJson.isBlank()) return Collections.emptyMap();
        try {
            JsonNode root = objectMapper.readTree(formatFieldsJson);
            if (!root.isArray()) return Collections.emptyMap();

            Map<String, UserFieldEntry> result = new HashMap<>();
            for (JsonNode node : root) {
                String fieldName = node.path("fieldName").asText(null);
                String typeStr = node.path("type").asText(null);
                String originalValue = node.path("originalValue").asText(null);
                if (fieldName == null) continue;

                FormatFieldType type;
                try {
                    type = typeStr == null ? FormatFieldType.SERVER_RELATIVE : FormatFieldType.valueOf(typeStr);
                } catch (IllegalArgumentException e) {
                    log.warn("Unknown format field type '{}' for field '{}', treating as SERVER_RELATIVE",
                            typeStr, fieldName);
                    type = FormatFieldType.SERVER_RELATIVE;
                }
                if (type == FormatFieldType.SERVER_RELATIVE) continue;

                UserFieldEntry entry;
                if (type == FormatFieldType.STRING_ENUM) {
                    Set<String> allowedValues = new HashSet<>();
                    node.path("values").forEach(v -> allowedValues.add(v.asText()));
                    entry = new UserFieldEntry(fieldName, type, originalValue, null, null, Set.copyOf(allowedValues), null, null, null);
                } else if (type == FormatFieldType.INTEGER || type == FormatFieldType.STRING) {
                    entry = boundedEntry(fieldName, type, originalValue, node);
                } else if (type == FormatFieldType.DATE_RANGE) {
                    // 깨진 항목 하나가 사용자 칸 전부를 버리게 두지 않는다 — 버리면 모든 {{…}} 가 풀리지 않은 채 DB 로 가서 0행이 나오고,
                    // 어느 칸이 깨졌는지 어디에도 남지 않는다. 깨진 칸을 이름으로 대고 만들기를 멈춘다.
                    try {
                        String[] pair = parseRangeJson(originalValue);
                        entry = new UserFieldEntry(fieldName, type, null, pair[0], pair[1], Set.of(), null, null, null);
                    } catch (IllegalArgumentException e) {
                        throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                                "format field '" + fieldName + "' 의 값이 올바르지 않아 SQL 을 만들 수 없습니다: " + e.getMessage());
                    }
                } else {
                    entry = new UserFieldEntry(fieldName, type, originalValue, null, null, Set.of(), null, null, null);
                }
                result.put(fieldName, entry);
            }
            return result;
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.warn("format_fields_json 파싱 실패, 모든 placeholder를 server-relative로 처리: {}", e.toString());
            return Collections.emptyMap();
        }
    }

    // 범위 없는 정수·길이 없는 문자열은 받을 값의 경계가 없다 — 깨진 DATE_RANGE 처럼 칸을 이름으로 대고 멈춘다.
    private static UserFieldEntry boundedEntry(String fieldName, FormatFieldType type, String originalValue, JsonNode node) {
        if (type == FormatFieldType.INTEGER) {
            Long min = SavedSqlParameters.integerOf(node.get("min"));
            Long max = SavedSqlParameters.integerOf(node.get("max"));
            if (min == null || max == null || SavedSqlParameters.integerOf(originalValue) == null) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                        "parameter '" + fieldName + "' has no readable min, max or default, so the SQL cannot be built");
            }
            return new UserFieldEntry(fieldName, type, originalValue, null, null, Set.of(), min, max, null);
        }
        JsonNode maxLength = node.get("maxLength");
        if (maxLength == null || !maxLength.isIntegralNumber() || originalValue == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "parameter '" + fieldName + "' has no readable maxLength or default, so the SQL cannot be built");
        }
        return new UserFieldEntry(fieldName, type, originalValue, null, null, Set.of(), null, null, maxLength.asInt());
    }

    // 음수는 괄호로 감싼다 — 자리 앞이 '-' 이면 '--' 가 되어 그 줄의 나머지를 주석으로 만든다.
    static String integerLiteral(long value) {
        return value < 0 ? "(" + value + ")" : String.valueOf(value);
    }

    private String[] parseRangeJson(String originalValue) {
        if (originalValue == null || originalValue.isBlank()) {
            throw new IllegalArgumentException("DATE_RANGE originalValue가 비어 있음");
        }
        try {
            JsonNode arr = objectMapper.readTree(originalValue);
            if (!arr.isArray() || arr.size() != 2) {
                throw new IllegalArgumentException("DATE_RANGE originalValue는 [start, end] 2-element JSON 배열이어야 함");
            }
            return new String[]{arr.get(0).asText(), arr.get(1).asText()};
        } catch (Exception e) {
            throw new IllegalArgumentException("DATE_RANGE originalValue 파싱 실패: " + e.getMessage(), e);
        }
    }

    private Map<String, String> validateOverrides(Map<String, UserFieldEntry> userFields,
                                                  Map<String, String> overrides) {
        if (overrides == null || overrides.isEmpty()) return Collections.emptyMap();

        Map<String, String> validated = new HashMap<>();
        Set<String> rangeKeys = new HashSet<>();
        for (Map.Entry<String, String> e : overrides.entrySet()) {
            if (validateOverride(userFields, e.getKey(), e.getValue())) {
                rangeKeys.add(e.getKey());
            }
            validated.put(e.getKey(), e.getValue());
        }
        validateRangePairs(userFields, validated, rangeKeys);
        return validated;
    }

    /** DATE_RANGE 의 한쪽이면 true. */
    private boolean validateOverride(Map<String, UserFieldEntry> userFields, String key, String value) {
        UserFieldEntry direct = userFields.get(key);
        if (direct != null) {
            switch (direct.type()) {
                case STRING_ENUM -> {
                    if (value == null || !direct.allowedValues().contains(value)) {
                        throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                                "format field '" + key + "' override 값은 저장할 때 정한 값 중 하나여야 합니다 (받은 값: "
                                        + value + ")");
                    }
                }
                case DATE -> requireIsoDate(key, value);
                case INTEGER -> {
                    Long n = SavedSqlParameters.integerOf(value);
                    if (n == null || n < direct.min() || n > direct.max()) {
                        throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                                "parameter '" + key + "' takes a whole number from " + direct.min() + " to "
                                        + direct.max() + " (got: " + value + ")");
                    }
                }
                case STRING -> {
                    if (value == null || value.length() > direct.maxLength()) {
                        throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                                "parameter '" + key + "' takes at most " + direct.maxLength() + " characters");
                    }
                    if (!SavedSqlParameters.literalSafe(value)) {
                        throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                                "parameter '" + key + "' takes no quote, backslash or control character");
                    }
                }
                default -> throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                        "format field '" + key + "'는 type " + direct.type()
                                + "이라 클라이언트 override 대상이 아닙니다.");
            }
            return false;
        }

        UserFieldEntry group = RangeKey.of(key).map(r -> userFields.get(r.group())).orElse(null);
        if (group != null && group.type() == FormatFieldType.DATE_RANGE) {
            requireIsoDate(key, value);
            return true;
        }

        throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                "format field '" + key + "'는 이 Saved SQL 에 등록된 override 대상이 아닙니다.");
    }

    // DATE_RANGE invariant: _start/_end pair 동시 + start ≤ end
    private void validateRangePairs(Map<String, UserFieldEntry> userFields, Map<String, String> validated,
                                    Set<String> rangeKeys) {
        for (UserFieldEntry entry : userFields.values()) {
            if (entry.type() != FormatFieldType.DATE_RANGE) continue;
            String startKey = RangeKey.startOf(entry.fieldName());
            String endKey = RangeKey.endOf(entry.fieldName());
            boolean hasStart = rangeKeys.contains(startKey);
            boolean hasEnd = rangeKeys.contains(endKey);
            if (hasStart != hasEnd) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                        "DATE_RANGE field '" + entry.fieldName() + "'는 _start와 _end를 함께 보내야 합니다.");
            }
            if (hasStart) {
                LocalDate start = LocalDate.parse(validated.get(startKey), FMT_DASH);
                LocalDate end = LocalDate.parse(validated.get(endKey), FMT_DASH);
                if (start.isAfter(end)) {
                    throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                            "DATE_RANGE field '" + entry.fieldName() + "'의 start가 end보다 큽니다 ("
                                    + validated.get(startKey) + " > " + validated.get(endKey) + ")");
                }
            }
        }
    }

    private void requireIsoDate(String key, String value) {
        if (!isIsoDate(value)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "format field '" + key + "' override 값은 yyyy-MM-dd 형식이어야 합니다 (받은 값: " + value + ")");
        }
    }

    // override 는 yyyy-MM-dd 로 받지만 자리의 칼럼은 원본 literal 의 자릿수다 — '202401' 자리에
    // '2024-04-01' 을 그대로 넣으면 에러 없이 0행이 난다.
    static String inShapeOf(String original, String isoDate) {
        if (original == null) return isoDate;
        LocalDate date = LocalDate.parse(isoDate, FMT_DASH);
        if (original.matches("\\d{6}")) return date.format(FMT_MONTH_COMPACT);
        if (original.matches("\\d{4}-\\d{2}")) return date.format(FMT_MONTH_DASH);
        if (original.matches("\\d{8}")) return date.format(FMT_DAY_COMPACT);
        if (original.matches("\\d{4}")) return String.valueOf(date.getYear());
        return isoDate;
    }

    private boolean isIsoDate(String value) {
        if (value == null || !ISO_DATE.matcher(value).matches()) return false;
        try {
            LocalDate.parse(value, FMT_DASH);
            return true;
        } catch (DateTimeParseException e) {
            return false;
        }
    }

    public List<FormatFieldDefinition> getFieldCatalog() {
        List<FormatFieldDefinition> catalog = new ArrayList<>();
        for (CatalogEntry e : catalogEntries(LocalDate.now(clock))) {
            catalog.add(new FormatFieldDefinition(e.name(), e.description() + " (" + e.compactLabel() + ")", e.compact()));
            // 연 단위는 compact/dash 가 같아 _dash 변형을 카탈로그에 내놓지 않는다 (LLM 이 고를 이유가 없다).
            if (!e.compact().equals(e.dash())) {
                catalog.add(new FormatFieldDefinition(e.name() + "_dash",
                        e.description() + " (" + e.dashLabel() + ")", e.dash()));
            }
        }
        return catalog;
    }

    /** {@code SERVER_RELATIVE} 자리로 쓸 수 있는 이름 — {@link #getFieldCatalog} 의 항목({@code _dash} 변형 포함). */
    public Set<String> catalogNames() {
        Set<String> names = new HashSet<>();
        for (FormatFieldDefinition d : getFieldCatalog()) {
            names.add(d.getName());
        }
        return names;
    }

    private Map<String, String[]> buildFieldValues() {
        Map<String, String[]> fields = new LinkedHashMap<>();
        for (CatalogEntry e : catalogEntries(LocalDate.now(clock))) {
            fields.put(e.name(), new String[]{e.compact(), e.dash()});
        }
        return fields;
    }

    // 카탈로그(LLM 에 보여주는 목록)와 치환 테이블의 단일 정의. 여기 없는 이름은 resolve 되지 않는다.
    // 값은 표현식으로 선언하고 계산은 DateExpressionEvaluator 가 한다 — gold SQL 템플릿과 같은
    // 엔진이라, "전월 말일" 이 두 곳에서 다르게 계산되는 일이 생기지 않는다.
    // 월·연 단위 항목은 `ym >= '2025-12'` 같은 월 문자열 컬럼용이다 — 일 단위 값을 넣으면
    // 문자열 비교 의미가 바뀌므로(`'2025-12-01' > '2025-12'`) 컬럼 자릿수에 맞는 항목을 고른다.
    // package-private: 기준일을 주입한 동치성 테스트가 부르는 자리다.
    List<CatalogEntry> catalogEntries(LocalDate today) {
        List<CatalogEntry> entries = new ArrayList<>();
        entries.add(day("today", "오늘 날짜", "today", today));
        entries.add(day("yesterday", "어제 날짜", "today - 1", today));
        entries.add(day("seven_days_ago", "7일 전 날짜", "today - 7", today));
        entries.add(day("thirty_days_ago", "30일 전 날짜", "today - 30", today));
        entries.add(day("this_week_start", "이번 주 월요일", "week_start(today)", today));
        entries.add(day("this_month_start", "이번 달 1일", "month_start(today)", today));
        entries.add(day("last_month_start", "전월 1일", "month_start(today - 1m)", today));
        entries.add(day("last_month_end", "전월 말일", "month_end(today - 1m)", today));
        entries.add(day("this_quarter_start", "이번 분기 시작일", "quarter_start(today)", today));
        entries.add(day("this_year_start", "올해 1월 1일", "year_start(today)", today));

        entries.add(month("this_month", "이번 달", "today", today));
        entries.add(month("last_month", "전월", "today - 1m", today));
        entries.add(month("three_months_ago", "3개월 전 달", "today - 3m", today));
        entries.add(month("six_months_ago", "6개월 전 달", "today - 6m", today));
        entries.add(month("twelve_months_ago", "12개월 전 달", "today - 12m", today));
        entries.add(month("same_month_last_year", "작년 같은 달", "today - 1y", today));
        entries.add(year("this_year", "올해", "today", today));
        entries.add(year("last_year", "작년", "today - 1y", today));
        return entries;
    }

    private static CatalogEntry day(String name, String description, String expr, LocalDate today) {
        return new CatalogEntry(name, description,
                eval(expr, today), "YYYYMMDD",
                eval("dash(" + expr + ")", today), "YYYY-MM-DD");
    }

    private static CatalogEntry month(String name, String description, String expr, LocalDate today) {
        return new CatalogEntry(name, description,
                eval("ym(" + expr + ")", today), "YYYYMM",
                eval("dash(ym(" + expr + "))", today), "YYYY-MM");
    }

    private static CatalogEntry year(String name, String description, String expr, LocalDate today) {
        String yyyy = eval("y(" + expr + ")", today);
        return new CatalogEntry(name, description, yyyy, "YYYY", yyyy, "YYYY");
    }

    // 카탈로그 표현식은 코드 리터럴이라 실패하면 버그다 — 사용자 입력처럼 삼키지 않는다.
    private static String eval(String expr, LocalDate today) {
        return DateExpressionEvaluator.evalToken(expr, today);
    }

    record CatalogEntry(String name, String description,
                                String compact, String compactLabel,
                                String dash, String dashLabel) {
    }

    // originalValue: DATE_RANGE 밖, rangeStart/rangeEnd: DATE_RANGE 만, min·max: INTEGER 만, maxLength: STRING 만 채운다.
    // allowedValues 는 STRING_ENUM 이 아니면 빈 집합.
    private record UserFieldEntry(String fieldName, FormatFieldType type, String originalValue,
                                  String rangeStart, String rangeEnd, Set<String> allowedValues,
                                  Long min, Long max, Integer maxLength) {
    }
}
