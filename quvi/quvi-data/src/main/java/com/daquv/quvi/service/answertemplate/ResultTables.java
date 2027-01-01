package com.daquv.quvi.service.answertemplate;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.daquv.quvi.dto.query.SqlResult;

/**
 * 템플릿이 참조하는 결과표 집합 — 키가 곧 템플릿의 테이블 참조명({@code Table1}…)이다.
 *
 * <p>컬럼 참조 세 형태를 한 자리에서 푼다: {@code df['T.col']} · {@code T['col']} ·
 * (표가 하나일 때만) {@code df['col']}·맨이름. 표가 둘 이상인데 테이블을 안 밝히면 <b>거절</b>한다 —
 * 아무 표에서나 찾아 주면 같은 이름의 컬럼이 둘일 때 어느 쪽을 셌는지 사용자가 알 방법이 없다.
 */
final class ResultTables {

    private final Map<String, ResultTable> tables;

    private ResultTables(Map<String, ResultTable> tables) {
        this.tables = tables;
    }

    static ResultTables of(Map<String, SqlResult> carriers) {
        Map<String, ResultTable> tables = new LinkedHashMap<>();
        if (carriers != null) {
            carriers.forEach((name, result) -> tables.put(name, new ResultTable(name, result)));
        }
        return new ResultTables(tables);
    }

    /** 이름이 표를 가리키면 그 표, 아니면 null. 표 이름도 대소문자를 가리지 않는다. */
    ResultTable table(String name) {
        ResultTable exact = tables.get(name);
        if (exact != null) {
            return exact;
        }
        for (Map.Entry<String, ResultTable> entry : tables.entrySet()) {
            if (entry.getKey().equalsIgnoreCase(name)) {
                return entry.getValue();
            }
        }
        return null;
    }

    /** 표가 하나일 때만 그 표. 여럿이면 예외 — {@code len(df)} 같은 표 전체 참조가 여기로 온다. */
    ResultTable single() {
        if (tables.size() != 1) {
            throw new TemplateEvalException(TemplateRule.TABLE_NOT_SPECIFIED,
                    "there are " + tables.size() + " tables, so say which one: " + names());
        }
        return tables.values().iterator().next();
    }

    ColumnVector column(String key) {
        int dot = key == null ? -1 : key.indexOf('.');
        if (dot > 0) {
            ResultTable table = table(key.substring(0, dot));
            if (table != null) {
                return require(table, key.substring(dot + 1));
            }
        }
        if (tables.size() == 1) {
            return require(tables.values().iterator().next(), key);
        }
        throw new TemplateEvalException(TemplateRule.TABLE_NOT_SPECIFIED, "column '" + key
                + "' needs its table named, one of " + String.join(", ", names()));
    }

    /** 표가 하나일 때, 맨이름이 그 표의 컬럼인가 — {@code {amt.sum()}}. 아니면 null. */
    ColumnVector bareColumn(String name) {
        return tables.size() == 1 ? tables.values().iterator().next().column(name) : null;
    }

    private static ColumnVector require(ResultTable table, String columnName) {
        ColumnVector column = table.column(columnName);
        if (column == null) {
            throw new TemplateEvalException(TemplateRule.UNKNOWN_COLUMN, "table '" + table.name() + "' has no column '"
                    + columnName + "'");
        }
        return column;
    }

    private List<String> names() {
        return new ArrayList<>(tables.keySet());
    }
    @Override
    public String toString() {
        return "표 " + names();
    }

}
