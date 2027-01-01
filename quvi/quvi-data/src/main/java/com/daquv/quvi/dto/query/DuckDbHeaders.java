package com.daquv.quvi.dto.query;

import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/**
 * DuckDB JDBC result-set metadata → 캐리어 헤더.
 *
 * <p>DuckDB JDBC 1.0.0 은 타입명을 <b>파라미터까지 붙여</b> 준다({@code DECIMAL(18,3)} ·
 * {@code INTEGER[]} · {@code STRUCT(...)}). {@link ColumnType#fromDuckDbToken} 은 정확 토큰만 받으므로
 * (부분 문자열 매칭은 {@code POINT} 를 정수로 오분류한다) 여기서 토큰과 precision/scale 로 분해한다.
 *
 * <p><b>DuckDB 가 말한 타입을 읽는 자리는 한 곳이어야 한다</b> — 갈리면 같은 컬럼이 어느 경로로 왔느냐에 따라
 * 다른 타입으로 기록된다.
 */
public final class DuckDbHeaders {

    private DuckDbHeaders() {
    }

    public static ColumnHeader of(String name, String typeName) {
        if (typeName == null || typeName.isBlank()) {
            return new ColumnHeader(name, ColumnType.OTHER);
        }
        String t = typeName.trim();
        // 배열/리스트: "INTEGER[]"·"INTEGER[3]" — nested 이므로 조인 키가 아니고 적재 시 VARCHAR 로 접힌다.
        if (t.endsWith("]")) {
            return new ColumnHeader(name, ColumnType.LIST);
        }
        int paren = t.indexOf('(');
        String token = paren >= 0 ? t.substring(0, paren).trim() : t;
        ColumnType type = ColumnType.fromDuckDbToken(token);
        if (type == ColumnType.DECIMAL && paren >= 0) {
            // DECIMAL(p,s) — precision/scale 을 그대로 실어 재파생 시 무손실 round-trip.
            int close = t.indexOf(')', paren);
            if (close > paren) {
                String[] ps = t.substring(paren + 1, close).split(",");
                try {
                    Integer precision = ps.length >= 1 && !ps[0].isBlank()
                            ? Integer.valueOf(ps[0].trim()) : null;
                    Integer scale = ps.length >= 2 && !ps[1].isBlank()
                            ? Integer.valueOf(ps[1].trim()) : null;
                    return new ColumnHeader(name, type, precision, scale);
                } catch (NumberFormatException ignore) {
                    // 방어적 — 파싱 실패 시 precision/scale 없이 둔다
                }
            }
        }
        return new ColumnHeader(name, type);
    }

    public static List<ColumnHeader> of(ResultSetMetaData md) throws SQLException {
        int count = md.getColumnCount();
        List<ColumnHeader> columns = new ArrayList<>(count);
        for (int i = 1; i <= count; i++) {
            columns.add(of(md.getColumnLabel(i), md.getColumnTypeName(i)));
        }
        return columns;
    }

    /** 전 행을 읽어 캐리어로. 대량 결과에는 쓰지 말 것 — 힙에 통째로 올린다. */
    public static SqlResult readAll(ResultSet rs) throws SQLException {
        List<ColumnHeader> columns = of(rs.getMetaData());
        List<Object[]> rows = new ArrayList<>();
        while (rs.next()) {
            Object[] row = new Object[columns.size()];
            for (int i = 0; i < columns.size(); i++) {
                row[i] = rs.getObject(i + 1);
            }
            rows.add(row);
        }
        return new SqlResult(columns, rows);
    }
}
