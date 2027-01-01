package com.daquv.quvi.service.sl.expr;

import com.daquv.quvi.service.sl.ColumnRef;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.daquv.quvi.service.sql.analyze.SqlAnalysisService.AnalyzeSqlResult;
import com.daquv.quvi.service.sql.analyze.SqlReferences;

/**
 * SQL 분석 응답의 references 블록 ({@code tables} + {@code columns}) 을 담는 값 타입.
 *
 * <p>cascade (delete/rename/reference-count) 와 NL2SQL 프롬프트 expression scope 결정
 * ({@code ExpressionScopeResolver}) 가 같은 추출 규칙을 공유하도록 한 곳에서 정의한다.
 * wrapper dummy table ({@link JoinExprAnalyzer#WRAPPER_DUMMY_TABLE}) 은 expression/join 본문을
 * {@code SELECT <expr> FROM dummy} 로 감싸 분석할 때 생기는 가짜 테이블이라 references 에서 제외한다.
 */
public record ExprReferences(Set<String> tables, List<ColumnRef> columns) {

    public static ExprReferences empty() {
        return new ExprReferences(new HashSet<>(), List.of());
    }

    public static ExprReferences from(AnalyzeSqlResult result) {
        SqlReferences.References references = result == null ? null : result.getReferences();
        if (references == null) return empty();
        Set<String> tables = new HashSet<>();
        for (String t : references.tables()) {
            if (!t.isBlank() && !JoinExprAnalyzer.WRAPPER_DUMMY_TABLE.equalsIgnoreCase(t)) {
                tables.add(t);
            }
        }
        List<ColumnRef> cols = new ArrayList<>();
        for (SqlReferences.ColumnRef c : references.columns()) {
            // table=null(unqualified 컬럼)도 보존한다 — FROM 없는 projection 조각의 컬럼명을
            // ExpressionScopeResolver 가 catalog 와 대조해 타 semantic table 컬럼을 거르는 데 쓰고, cascade 는 그 이름을 가진
            // semantic table 이 하나뿐일 때 그 semantic table 의 참조로 센다.
            if (c.column() == null) continue;
            if (c.table() != null && JoinExprAnalyzer.WRAPPER_DUMMY_TABLE.equalsIgnoreCase(c.table())) continue;
            cols.add(new ColumnRef(c.table(), c.column()));
        }
        return new ExprReferences(tables, cols);
    }
}
