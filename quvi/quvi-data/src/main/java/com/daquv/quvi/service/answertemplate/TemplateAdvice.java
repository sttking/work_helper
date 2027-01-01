package com.daquv.quvi.service.answertemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 어긴 규칙 → 고치는 법과 고친 예. 예는 실패한 구멍의 식이 가리킨 표와 컬럼으로 쓰고, 그 표에서 <b>실제로 채워지는</b> 식만 낸다
 * — 텍스트 컬럼에 {@code .sum()} 을 쓰거나 빈 표에서 위치로 꺼내면 예가 스스로 실패해 부른 쪽이 같은 벽을 또 두드린다. 예가
 * 다른 표·다른 컬럼을 가리켜도 부른 쪽이 그대로 옮겨 엉뚱한 구멍을 고친다. 컬럼 이름은 쓰되 셀 값은 쓰지 않는다.
 */
final class TemplateAdvice {

    private static final Pattern QUOTED_KEY = Pattern.compile("\\[\\s*(['\"])(.+?)\\1\\s*\\]");

    private static final String ALLOWED = "A hole reads values: a column as table1['col'] with .sum(), .mean(), "
            + ".count(), .tolist() or .iloc[i]; len(table1); + - * / // % **; comparisons, and/or/not and "
            + "`x if cond else y`; round, abs, min, max, sum, len, int, float, str and sorted.";

    record Advice(String fix, String example) {
    }

    /** @param numeric 첫 비어 있지 않은 셀이 수인 컬럼 — {@code .sum()} 이 채워지는 컬럼 */
    record Column(String name, boolean numeric) {
    }

    record Shape(List<Column> columns, int rowCount) {
    }

    private TemplateAdvice() {
    }

    /** @param shapes 표 이름({@code table1}…) → 그 표의 모양, 표를 건 순서대로 */
    static Advice of(TemplateRule rule, String expression, Map<String, Shape> shapes) {
        String table = tableOf(expression, shapes);
        Shape shape = table == null ? null : shapes.get(table);
        Column column = shape == null ? null : columnOf(rule, expression, shape);
        return switch (rule) {
            case FRAME_OPERATION -> new Advice("A hole cannot filter, group, sort or search rows. Get exactly the rows "
                    + "you will read first, one row per value (for example one row per month): write a SQL that makes just "
                    + "those rows, run it with ExecuteSql, and put exactly that SQL, unchanged, in `tables[].sql`. Then read "
                    + "each value by position. .iloc[i] counts "
                    + "rows of the whole table" + rows(shape) + ", so check that the row you read is the one you "
                    + "mean.", at(table, shape, column, "iloc[0]"));
            case SLICE_OR_LAMBDA -> new Advice("Inside a hole ':' is only the format separator, so slices, lambdas "
                    + "and dict literals do not work. Take the values one at a time.", twoValues(table, shape, column));
            case UNKNOWN_COLUMN -> new Advice("Use a column exactly as `tables` lists it."
                    + closest(expression, shape), reading(table, shape, column));
            case UNKNOWN_NAME -> new Advice("Tables are named table1, table2, … in the order of `tables`; name a "
                    + "table, then a column.", reading(table, shape, firstReadable(shape)));
            case TABLE_NOT_SPECIFIED -> new Advice("There is more than one table: name the table in front of the "
                    + "column.", reading(table, shape, firstReadable(shape)));
            case NOT_A_NUMBER -> new Advice("This arithmetic or format needs numeric cells, and the column holds "
                    + "text or empty cells. Use .count() to count, or read a numeric column. A column of "
                    + "several rows is not a number either: arithmetic takes single values, so compute a value per row "
                    + "in the SQL.",
                    column == null ? null : "{" + ref(table, column) + ".count()}");
            case FORMAT_SPEC -> new Advice("After the expression ':' takes ',' for thousands separators and '.Nf' "
                    + "for N decimals, with '+' first to show the sign; there is no '%' format, write a percentage as `{a / b * 100:.1f}%`.",
                    total(table, shape));
            case POSITION_OUT_OF_RANGE -> new Advice("The position is outside the rows. Positions start at 0 and a "
                    + "negative one counts from the end; `tables` lists each table's rowCount.",
                    at(table, shape, column, "iloc[-1]"));
            case EMPTY_AGGREGATE -> new Advice("There are no values to aggregate here: the table may be empty "
                    + "(see rowCount in `tables`). Say so in the sentence instead of averaging.", null);
            case NOT_A_VALUE -> new Advice("Reduce the table or column to one value first.",
                    table == null ? null : "{len(" + table + ")}");
            case DIVISION_BY_ZERO -> new Advice("The divisor is 0 on these rows, so the figure is not defined. "
                    + "Leave it out of the sentence and say that it is not defined.", null);
            case MISSING_PARENTHESES -> new Advice("Put the sum or difference in parentheses before dividing it: "
                    + "`{(a - b) / b * 100:.1f}`.", null);
            case SYNTAX, OTHER -> new Advice(ALLOWED, total(table, shape));
        };
    }

    private static String rows(Shape shape) {
        return shape == null ? "" : " (this table has " + shape.rowCount() + ")";
    }

    private static String ref(String table, Column column) {
        return table + "['" + column.name() + "']";
    }

    /** 위치로 꺼내는 예 — 행이 있어야 채워진다. */
    private static String at(String table, Shape shape, Column column, String position) {
        return column == null || shape.rowCount() == 0 ? null : "{" + ref(table, column) + "." + position + "}";
    }

    private static String twoValues(String table, Shape shape, Column column) {
        if (column == null || shape.rowCount() < 2) {
            return at(table, shape, column, "tolist()[0]");
        }
        return "{" + ref(table, column) + ".tolist()[0]}, {" + ref(table, column) + ".tolist()[1]}";
    }

    /** 그 컬럼을 읽는 예 — 수면 합, 아니면 첫 값, 행이 없으면 셈. */
    private static String reading(String table, Shape shape, Column column) {
        if (column == null) {
            return null;
        }
        if (column.numeric()) {
            return "{" + ref(table, column) + ".sum()}";
        }
        return shape.rowCount() > 0 ? "{" + ref(table, column) + ".iloc[0]}" : "{" + ref(table, column) + ".count()}";
    }

    /** 수 형식이 걸리는 예 — 수 컬럼의 합, 수 컬럼이 없으면 행 수. */
    private static String total(String table, Shape shape) {
        if (table == null) {
            return null;
        }
        for (Column column : shape.columns()) {
            if (column.numeric()) {
                return "{" + ref(table, column) + ".sum():,.0f}";
            }
        }
        return "{len(" + table + "):,}";
    }

    private static Column firstReadable(Shape shape) {
        if (shape == null || shape.columns().isEmpty()) {
            return null;
        }
        return shape.columns().stream().filter(Column::numeric).findFirst().orElse(shape.columns().get(0));
    }

    /** 식이 이름으로 가리킨 표, 없으면 첫 표. */
    private static String tableOf(String expression, Map<String, Shape> shapes) {
        if (shapes.isEmpty()) {
            return null;
        }
        if (expression != null) {
            for (String name : shapes.keySet()) {
                if (Pattern.compile("\\b" + Pattern.quote(name) + "\\b", Pattern.CASE_INSENSITIVE)
                        .matcher(expression).find()) {
                    return name;
                }
            }
        }
        return shapes.keySet().iterator().next();
    }

    /**
     * 예가 읽을 컬럼. 필터는 값을 읽을 컬럼이 조건 뒤에 오므로 식에서 마지막으로 쓴 실제 컬럼이고, 그 밖은 틀린 키와 가장
     * 비슷한 컬럼이다. 둘 다 없으면 읽기 좋은 첫 컬럼(수 컬럼 우선). 컬럼이 없는 표면 null.
     */
    private static Column columnOf(TemplateRule rule, String expression, Shape shape) {
        if (shape.columns().isEmpty()) {
            return null;
        }
        List<String> keys = keysOf(expression);
        if (rule == TemplateRule.FRAME_OPERATION) {
            for (int i = keys.size() - 1; i >= 0; i--) {
                Column real = real(keys.get(i), shape);
                if (real != null) {
                    return real;
                }
            }
            return firstReadable(shape);
        }
        for (String key : keys) {
            if (real(key, shape) == null) {
                Column near = nearest(key, shape);
                if (near != null) {
                    return near;
                }
            }
        }
        for (String key : keys) {
            Column real = real(key, shape);
            if (real != null) {
                return real;
            }
        }
        return firstReadable(shape);
    }

    /** 틀린 키와 가장 비슷한 컬럼이 있을 때만 그 사실을 말한다. */
    private static String closest(String expression, Shape shape) {
        if (shape == null) {
            return "";
        }
        for (String key : keysOf(expression)) {
            if (real(key, shape) == null) {
                Column near = nearest(key, shape);
                if (near != null) {
                    return " The closest column is '" + near.name() + "'.";
                }
            }
        }
        return "";
    }

    private static Column real(String key, Shape shape) {
        for (Column column : shape.columns()) {
            if (column.name().equalsIgnoreCase(key)) {
                return column;
            }
        }
        return null;
    }

    /** 식에 따옴표로 쓴 키들 — {@code 'Table1.cnt'} 는 표 이름을 뗀 컬럼만. */
    private static List<String> keysOf(String expression) {
        List<String> keys = new ArrayList<>();
        if (expression == null) {
            return keys;
        }
        Matcher m = QUOTED_KEY.matcher(expression);
        while (m.find()) {
            String key = m.group(2);
            int dot = key.indexOf('.');
            keys.add(dot > 0 ? key.substring(dot + 1) : key);
        }
        return keys;
    }

    private static Column nearest(String written, Shape shape) {
        String target = squash(written);
        for (Column column : shape.columns()) {
            String candidate = squash(column.name());
            boolean contained = candidate.length() >= 3 && target.length() >= 3
                    && (candidate.contains(target) || target.contains(candidate));
            if (candidate.equals(target) || contained || (target.length() >= 4 && distance(candidate, target) <= 2)) {
                return column;
            }
        }
        return null;
    }

    // 철자 한두 글자 차이(amout ↔ amount)를 같은 컬럼으로 읽는다.
    private static int distance(String a, String b) {
        int[] previous = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) {
            previous[j] = j;
        }
        for (int i = 1; i <= a.length(); i++) {
            int[] current = new int[b.length() + 1];
            current[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int swap = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                current[j] = Math.min(Math.min(current[j - 1], previous[j]) + 1, previous[j - 1] + swap);
            }
            previous = current;
        }
        return previous[b.length()];
    }

    private static String squash(String name) {
        return name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9가-힣]", "");
    }
}
