package com.daquv.quvi.service.sql;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.exception.StatementRefusedException;
import com.daquv.quvi.service.sql.SalesforceService.SObjectDescribe;
import com.daquv.quvi.service.sql.SalesforceService.SObjectField;
import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.sqlast.exp.AggFunc;
import com.daquv.quvi.sqlast.exp.Alias;
import com.daquv.quvi.sqlast.exp.Anonymous;
import com.daquv.quvi.sqlast.exp.Column;
import com.daquv.quvi.sqlast.exp.Func;
import com.daquv.quvi.sqlast.exp.Identifier;
import com.daquv.quvi.sqlast.exp.Select;
import com.daquv.quvi.sqlast.exp.Subquery;
import com.daquv.quvi.sqlast.exp.Table;
import com.daquv.quvi.sqlast.exp.Var;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.TextNode;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * SOQL 결과의 모양 — 컬럼마다 이름, describe 가 알린 타입, 응답 JSON 에서 값을 꺼낼 경로.
 *
 * <p>응답에는 타입이 없고 관계 경로는 중첩 객체({@code Account: {Name: …}})로 온다. 컬럼 이름은 SELECT 에 쓴 경로 그대로다
 * ({@code Account.Name}) — FROM 별칭이나 객체 이름으로 시작했으면 그 앞 조각은 뗀다(응답도 그것을 싣지 않는다).
 * 집계 질의의 응답은 평평하다: 별칭, 없으면 field 의 마지막 조각, 식이면 {@code expr0}·{@code expr1}… 이다.
 */
final class SoqlShape {

    private static final Dialect SOQL = Dialect.of("soql");

    private static final Set<String> AGGREGATES = Set.of("COUNT", "COUNT_DISTINCT", "SUM", "AVG", "MIN", "MAX");

    private static final Set<String> INTEGER_FUNCTIONS = Set.of(
            "CALENDAR_MONTH", "CALENDAR_QUARTER", "CALENDAR_YEAR", "DAY_IN_MONTH", "DAY_IN_WEEK", "DAY_IN_YEAR",
            "FISCAL_MONTH", "FISCAL_QUARTER", "FISCAL_YEAR", "HOUR_IN_DAY", "WEEK_IN_MONTH", "WEEK_IN_YEAR",
            "GROUPING");

    // 응답의 datetime 은 `2024-01-15T10:00:00.000+0000` 이다 — 오프셋에 콜론이 없어 ISO 파서가 못 읽는다.
    private static final DateTimeFormatter DATETIME = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSZ");

    private SoqlShape() {
    }

    /** 한 컬럼 — {@code key} 는 응답 record 안의 경로(대소문자 무시)다. */
    record Output(ColumnHeader header, List<String> key) {

        Object read(JsonNode record) {
            JsonNode node = record;
            for (String part : key) {
                node = child(node, part);
                if (node == null) {
                    return null;
                }
            }
            return convert(node, header.type());
        }
    }

    /** SELECT 한 자리. {@code path} 는 field 경로, {@code function} 은 식이면 그 이름(대문자)이다. */
    private record Item(String alias, List<String> path, String function, String fieldsScope) {
    }

    static final class Plan {
        private final String object;
        private final List<Item> items;
        private final boolean aggregate;
        private final boolean grouped;
        private final boolean offset;

        private Plan(String object, List<Item> items, boolean aggregate, boolean grouped, boolean offset) {
            this.object = object;
            this.items = items;
            this.aggregate = aggregate;
            this.grouped = grouped;
            this.offset = offset;
        }

        /** Bulk API 2.0 query 가 받는 모양인가 — 집계·{@code OFFSET}·{@code FIELDS()} 는 Bulk query 가 받지 않는다. */
        boolean bulkQueryable() {
            return !aggregate && !offset && items.stream().allMatch(item -> item.fieldsScope() == null);
        }

        /** {@code SELECT COUNT() FROM …} — 행이 아니라 {@code totalSize} 로 답한다. */
        boolean countOnly() {
            return items.size() == 1 && "COUNT".equals(items.get(0).function()) && items.get(0).path().isEmpty()
                    && !grouped;
        }

        List<Output> outputs(Function<String, SObjectDescribe> describe) {
            if (countOnly()) {
                Item only = items.get(0);
                return List.of(new Output(new ColumnHeader(only.alias() != null ? only.alias() : "expr0",
                        ColumnType.BIGINT), List.of()));
            }
            List<Output> outputs = new ArrayList<>();
            int expression = 0;
            for (Item item : items) {
                if (item.fieldsScope() != null) {
                    for (SObjectField field : describe.apply(object).fields()) {
                        if (inScope(field, item.fieldsScope())) {
                            outputs.add(new Output(header(field.name(), field), List.of(field.name())));
                        }
                    }
                    continue;
                }
                if (item.function() == null) {
                    String name = item.alias() != null ? item.alias() : String.join(".", item.path());
                    SObjectField field = resolve(object, item.path(), describe);
                    List<String> key = aggregate
                            ? List.of(item.alias() != null ? item.alias() : item.path().get(item.path().size() - 1))
                            : item.path();
                    outputs.add(new Output(header(name, field), key));
                    continue;
                }
                String key;
                if (item.alias() != null) {
                    key = item.alias();
                } else if (aggregate || item.path().isEmpty()) {
                    key = "expr" + expression++;
                } else {
                    key = null;
                }
                SObjectField argument = item.path().isEmpty() ? null : resolve(object, item.path(), describe);
                String name = key != null ? key : String.join(".", item.path());
                outputs.add(new Output(functionHeader(name, item.function(), argument),
                        key != null ? List.of(key) : item.path()));
            }
            return outputs;
        }
    }

    /**
     * SELECT 목록을 읽는다. 자식 관계 서브쿼리는 여기서 거절한다 — 그 결과는 행마다 중첩된 목록이라 표가 아니다.
     *
     * @throws StatementRefusedException 표로 읽을 수 없는 SELECT
     */
    static Plan plan(String soql) {
        Expression parsed;
        try {
            parsed = SqlAst.parseOne(soql, SOQL);
        } catch (RuntimeException e) {
            throw new StatementRefusedException("SOQL 을 읽지 못했습니다 — " + e.getMessage(), e);
        }
        if (!(parsed instanceof Select select) || !(select.node("from") != null
                && select.node("from").node("this") instanceof Table table)) {
            throw new StatementRefusedException("SOQL 은 SELECT … FROM <객체> 하나여야 합니다.", null);
        }
        String object = table.name();
        String alias = table.aliasName();
        boolean grouped = select.node("group") != null;
        boolean aggregate = grouped;
        List<Item> items = new ArrayList<>();
        for (Expression projection : select.projections()) {
            String itemAlias = null;
            Expression body = projection;
            if (projection instanceof Alias aliased) {
                itemAlias = aliased.node("alias") instanceof Identifier name ? name.name() : null;
                body = aliased.node("this");
            }
            if (body instanceof Subquery) {
                throw new StatementRefusedException("SELECT 안의 자식 관계 서브쿼리((SELECT … FROM Contacts))는 행마다 중첩된"
                        + " 목록이라 표로 읽지 않습니다 — 자식 객체를 FROM 에 두고 부모 id 로 거르는 질의로 따로 읽으세요.", null);
            }
            if (body instanceof Column column) {
                items.add(new Item(itemAlias, path(column, object, alias), null, null));
            } else if (body instanceof Func function) {
                String name = functionName(function);
                if ("FIELDS".equals(name)) {
                    Expression scope = function.arguments().isEmpty() ? null : function.arguments().get(0);
                    items.add(new Item(null, List.of(), null,
                            scope instanceof Var word ? word.string("this").toUpperCase(Locale.ROOT) : "ALL"));
                    continue;
                }
                aggregate |= function instanceof AggFunc || AGGREGATES.contains(name);
                items.add(new Item(itemAlias, argumentPath(function, object, alias), name, null));
            } else {
                throw new StatementRefusedException("SOQL 의 SELECT 에는 field·관계 경로·함수만 올 수 있습니다: "
                        + projection.sql(SOQL), null);
            }
        }
        return new Plan(object, List.copyOf(items), aggregate, grouped, select.node("offset") != null);
    }

    private static String functionName(Func function) {
        String name = function instanceof Anonymous anonymous ? anonymous.string("this") : function.kind();
        return name == null ? "" : name.toUpperCase(Locale.ROOT);
    }

    // 함수 안쪽 첫 field 경로 — convertTimezone(CreatedDate) 처럼 겹쳐도 맨 안쪽 field 의 타입이 결과 타입을 정한다.
    private static List<String> argumentPath(Func function, String object, String alias) {
        for (Expression argument : function.arguments()) {
            if (argument instanceof Column column) {
                return path(column, object, alias);
            }
            if (argument instanceof Func inner) {
                List<String> innerPath = argumentPath(inner, object, alias);
                if (!innerPath.isEmpty()) {
                    return innerPath;
                }
            }
        }
        return List.of();
    }

    private static List<String> path(Column column, String object, String alias) {
        List<String> parts = new ArrayList<>(4);
        column.path().forEach(part -> parts.add(part.name()));
        if (parts.size() > 1 && (parts.get(0).equalsIgnoreCase(object)
                || (alias != null && parts.get(0).equalsIgnoreCase(alias)))) {
            parts.remove(0);
        }
        return List.copyOf(parts);
    }

    /** 경로를 describe 로 따라간다. 못 따라가면 {@code null} — 그 컬럼은 문자열로 둔다. */
    private static SObjectField resolve(String object, List<String> path, Function<String, SObjectDescribe> describe) {
        if (path.isEmpty()) {
            return null;
        }
        SObjectDescribe at = describe.apply(object);
        for (int i = 0; i < path.size() - 1 && at != null; i++) {
            SObjectField reference = at.relationship(path.get(i));
            // 다형 관계(Owner → User·Group)는 첫 대상의 describe 를 쓴다 — 거기서 읽을 수 있는 것은 공통 field 뿐이다.
            at = reference == null || reference.referenceTo().isEmpty() ? null
                    : describe.apply(reference.referenceTo().get(0));
        }
        return at == null ? null : at.field(path.get(path.size() - 1));
    }

    private static boolean inScope(SObjectField field, String scope) {
        return switch (scope) {
            case "CUSTOM" -> field.custom();
            case "STANDARD" -> !field.custom();
            default -> true;
        };
    }

    private static ColumnHeader header(String name, SObjectField field) {
        if (field == null) {
            return new ColumnHeader(name, ColumnType.VARCHAR);
        }
        ColumnType type = columnTypeOf(field.type());
        if (type == ColumnType.DECIMAL) {
            return field.precision() > 0
                    ? new ColumnHeader(name, ColumnType.DECIMAL, field.precision(), field.scale())
                    : new ColumnHeader(name, ColumnType.DOUBLE);
        }
        return new ColumnHeader(name, type);
    }

    private static ColumnHeader functionHeader(String name, String function, SObjectField argument) {
        if (INTEGER_FUNCTIONS.contains(function)) {
            return new ColumnHeader(name, ColumnType.INTEGER);
        }
        return switch (function) {
            case "COUNT", "COUNT_DISTINCT" -> new ColumnHeader(name, ColumnType.BIGINT);
            case "AVG", "DISTANCE" -> new ColumnHeader(name, ColumnType.DOUBLE);
            case "DAY_ONLY" -> new ColumnHeader(name, ColumnType.DATE);
            // 합은 field 의 자릿수를 넘을 수 있다 — scale 만 지키고 정수부는 넓힌다.
            case "SUM" -> {
                ColumnHeader field = header(name, argument);
                yield switch (field.type()) {
                    case INTEGER, BIGINT -> new ColumnHeader(name, ColumnType.BIGINT);
                    case DECIMAL -> new ColumnHeader(name, ColumnType.DECIMAL, 38, field.scale());
                    default -> new ColumnHeader(name, ColumnType.DOUBLE);
                };
            }
            case "MIN", "MAX", "CONVERTCURRENCY", "CONVERTTIMEZONE" -> header(name, argument);
            default -> new ColumnHeader(name, ColumnType.VARCHAR);
        };
    }

    /** describe 의 field 타입 → 소스 타입. 숫자형 셋은 precision·scale 이 있으면 {@link ColumnType#DECIMAL} 이다. */
    static ColumnType columnTypeOf(String salesforceType) {
        if (salesforceType == null) {
            return ColumnType.VARCHAR;
        }
        return switch (salesforceType.toLowerCase(Locale.ROOT)) {
            case "boolean" -> ColumnType.BOOLEAN;
            case "int" -> ColumnType.INTEGER;
            case "long" -> ColumnType.BIGINT;
            case "double", "currency", "percent" -> ColumnType.DECIMAL;
            case "date" -> ColumnType.DATE;
            // 응답이 오프셋을 싣는 순간값이다 — 오프셋을 버리면 다른 DB 의 현지 시각과 조인할 때 말없이 어긋난다.
            case "datetime" -> ColumnType.TIMESTAMP_TZ;
            case "time" -> ColumnType.TIME;
            // 복합 field(주소·위치)는 객체로 온다.
            case "address", "location" -> ColumnType.JSON;
            default -> ColumnType.VARCHAR;
        };
    }

    static Object convert(JsonNode value, ColumnType type) {
        if (value == null || value.isNull() || value.isMissingNode()) {
            return null;
        }
        String text = value.isValueNode() ? value.asText() : value.toString();
        return switch (type) {
            case BOOLEAN -> value.isBoolean() ? value.booleanValue() : Boolean.valueOf(text);
            case INTEGER -> value.isNumber() ? Integer.valueOf(value.intValue()) : Integer.valueOf(text);
            case BIGINT -> value.isNumber() ? Long.valueOf(value.longValue()) : Long.valueOf(text);
            case DECIMAL -> value.isNumber() ? value.decimalValue() : new BigDecimal(text);
            case DOUBLE -> value.isNumber() ? Double.valueOf(value.doubleValue()) : Double.valueOf(text);
            case TIMESTAMP_TZ -> instant(text);
            // `13:30:00.000Z` — Salesforce 의 time 은 날짜 없는 벽시계라 Z 는 뜻이 없다.
            case TIME -> text.endsWith("Z") ? text.substring(0, text.length() - 1) : text;
            default -> text;
        };
    }

    private static Object instant(String text) {
        try {
            return OffsetDateTime.parse(text, DATETIME);
        } catch (DateTimeParseException e) {
            try {
                return OffsetDateTime.parse(text);
            } catch (DateTimeParseException again) {
                return text;
            }
        }
    }

    /** Bulk 결과 CSV 의 한 칸 — 빈 칸은 NULL 이다(Salesforce 는 빈 글을 저장하지 않는다). */
    static Object convertText(String text, ColumnType type) {
        return text == null || text.isEmpty() ? null : convert(TextNode.valueOf(text), type);
    }

    // 응답의 키는 API 이름 철자다 — 질의에 소문자로 써도 같은 field 다.
    private static JsonNode child(JsonNode node, String name) {
        if (node == null || !node.isObject()) {
            return null;
        }
        JsonNode exact = node.get(name);
        if (exact != null) {
            return exact.isNull() ? null : exact;
        }
        for (Iterator<Map.Entry<String, JsonNode>> fields = node.fields(); fields.hasNext(); ) {
            Map.Entry<String, JsonNode> field = fields.next();
            if (field.getKey().equalsIgnoreCase(name)) {
                return field.getValue().isNull() ? null : field.getValue();
            }
        }
        return null;
    }
}
