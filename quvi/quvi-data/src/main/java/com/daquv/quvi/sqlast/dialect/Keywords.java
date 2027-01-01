package com.daquv.quvi.sqlast.dialect;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 방언이 공유하는 예약어. 방언은 여기에 더하고, 그 방언에서 예약어가 아니라 실제 이름으로 쓰이는
 * 단어만 {@link #without} 으로 뺀다 — 무엇을 뺐는지는 그 방언 클래스에 적힌다.
 */
public final class Keywords {

    private Keywords() {
    }

    public static final Set<String> COMMON = Set.of(
            "ALL", "AND", "ANY", "AS", "ASC", "BETWEEN", "BY", "CASE", "CAST", "CROSS", "CUBE",
            "CURRENT", "DESC", "DISTINCT", "ELSE", "END", "ESCAPE", "EXCEPT", "EXISTS", "FALSE",
            "FETCH", "FILTER", "FIRST", "FOLLOWING", "FOR", "FROM", "FULL", "GROUP", "GROUPING", "HAVING",
            "ILIKE", "IN", "INNER", "INTERSECT", "INTERVAL", "INTO", "IS", "JOIN", "LAST", "LATERAL",
            "LEFT", "LIKE", "LIMIT", "NATURAL", "NEXT", "NOT", "NULL", "NULLS", "OFFSET", "ON",
            "ONLY", "OR", "ORDER", "ORDINALITY", "OUTER", "OVER", "PARTITION", "PERCENT", "PIVOT", "PRECEDING",
            "QUALIFY", "RANGE",
            "RECURSIVE",
            "RIGHT", "ROLLUP", "ROW", "ROWS", "SELECT", "SETS", "SOME", "THEN", "TIES", "TRUE", "UNPIVOT",
            "UNBOUNDED", "UNION", "USING", "VALUES", "WHEN", "WHERE", "WINDOW", "WITH", "WITHIN");

    public static Set<String> plus(String... extra) {
        Set<String> merged = new LinkedHashSet<>(COMMON);
        merged.addAll(Arrays.asList(extra));
        return Set.copyOf(merged);
    }

    public static Set<String> without(Set<String> keywords, String... removed) {
        Set<String> rest = new LinkedHashSet<>(keywords);
        Arrays.asList(removed).forEach(rest::remove);
        return Set.copyOf(rest);
    }
}
