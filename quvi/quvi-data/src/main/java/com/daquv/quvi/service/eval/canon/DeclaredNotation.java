package com.daquv.quvi.service.eval.canon;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.ColumnNotation;
import com.daquv.quvi.service.eval.spill.Cursor;
import com.daquv.quvi.service.eval.spill.Spools;
import com.daquv.quvi.service.sql.analyze.SelectAliasTrace;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.dialect.Dialect;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 결과 열을 원본 컬럼까지 되짚어, 그 semantic column 에 Notation 이 선언돼 있으면 열 값을 구분자 없는 형태로 바꾼다.
 *
 * <p>값을 보고 추측하지 않는다 — 되짚지 못한 열, 선언이 없는 열, 패턴에 맞지 않는 값은 그대로 둔다.
 */
public final class DeclaredNotation {

    /** 결과 열이 되짚인 (테이블, 컬럼) 의 Notation. 테이블을 모르면 null 을 넘긴다. 미선언은 empty. */
    @FunctionalInterface
    public interface Lookup {
        Optional<String> lookup(String table, String column);
    }

    private DeclaredNotation() {
    }

    static SqlResult apply(SqlResult result, String sql, Dialect dialect, Lookup lookup,
                           String side, List<String> notes) {
        if (lookup == null || result == null || result.isEmpty() || sql == null || sql.isBlank()) return result;
        List<SelectAliasTrace.SourceColumn> sources;
        try {
            sources = SelectAliasTrace.extractByPosition(SqlAst.parseOne(sql, dialect),
                    result.columns().stream().map(ColumnHeader::name).toList());
        } catch (RuntimeException e) {
            return result;
        }
        // 표기가 선언된 열을 먼저 정하고 행은 한 번만 훑는다 — 열마다 훑으면 디스크로 간 결과를 열 수만큼 다시 읽는다.
        Map<Integer, String> patterns = new LinkedHashMap<>();
        for (int i = 0; i < result.columnCount(); i++) {
            SelectAliasTrace.SourceColumn source = sources.get(i);
            if (source == null) continue;
            String pattern = lookup.lookup(source.table(), source.column()).orElse(null);
            if (pattern == null) continue;
            patterns.put(i, pattern);
        }
        if (patterns.isEmpty()) return result;
        List<Object[]> rows = Spools.newRows(Spools.scopeOf(result.rows()));
        Map<Integer, Integer> changed = new LinkedHashMap<>();
        try (Cursor<Object[]> c = Cursor.of(result.rows())) {
            while (c.hasNext()) {
                Object[] row = c.next();
                Object[] out = row == null ? null : row.clone();
                if (out != null) {
                    for (Map.Entry<Integer, String> e : patterns.entrySet()) {
                        int i = e.getKey();
                        if (i >= out.length) continue;
                        String canonical = ColumnNotation.canonical(e.getValue(), out[i]);
                        if (canonical == null) continue;
                        if (!canonical.equals(String.valueOf(out[i]))) changed.merge(i, 1, Integer::sum);
                        out[i] = canonical;
                    }
                }
                rows.add(out);
            }
        }
        List<ColumnHeader> headers = new ArrayList<>(result.columns());
        for (Map.Entry<Integer, String> e : patterns.entrySet()) {
            int i = e.getKey();
            // 바꾼 값이 하나도 없어도 열 전체를 문자열로 읽는다 — 202601 이 숫자로 남으면 상대 열의 "202601"
            // 과는 맞지만 표시가 갈린다.
            headers.set(i, headers.get(i).withType(ColumnType.VARCHAR));
            int n = changed.getOrDefault(i, 0);
            if (n > 0) {
                notes.add(side + " notation normalized — " + result.columns().get(i).name() + " as " + e.getValue()
                        + " (" + n + " values)");
            }
        }
        return new SqlResult(headers, rows);
    }
}
