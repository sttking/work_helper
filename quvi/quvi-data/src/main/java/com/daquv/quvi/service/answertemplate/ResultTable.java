package com.daquv.quvi.service.answertemplate;

import java.util.ArrayList;
import java.util.List;

import com.daquv.quvi.dto.query.SqlResult;

/**
 * 답변 템플릿이 보는 결과표 하나 — 캐리어({@link SqlResult})를 그대로 읽는다.
 *
 * <p>표본이 아니라 <b>전수</b>다. 표본으로 센 값은 틀린 값이다.
 */
final class ResultTable {

    private final String name;
    private final SqlResult source;

    ResultTable(String name, SqlResult source) {
        this.name = name;
        this.source = source;
    }

    String name() {
        return name;
    }

    int rowCount() {
        return source == null ? 0 : source.rowCount();
    }

    List<String> columnNames() {
        return source == null ? List.of() : source.columnNames();
    }

    /** 컬럼 조회는 캐리어 규칙(case-insensitive, first-match)을 그대로 따른다. 없으면 null. */
    ColumnVector column(String columnName) {
        if (source == null) {
            return null;
        }
        int index = source.indexOf(columnName);
        if (index < 0) {
            return null;
        }
        List<Object> values = new ArrayList<>(source.rowCount());
        for (Object[] row : source.rows()) {
            values.add(cell(row, index));
        }
        return new ColumnVector.Full(name + "." + source.columns().get(index).name(), values);
    }

    private static Object cell(Object[] row, int index) {
        return row != null && index < row.length ? row[index] : null;
    }

    @Override
    public String toString() {
        return "표 '" + name + "'";
    }

}
