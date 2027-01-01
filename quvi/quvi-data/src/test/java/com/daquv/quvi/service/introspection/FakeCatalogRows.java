package com.daquv.quvi.service.introspection;

import org.mockito.MockSettings;
import org.mockito.quality.Strictness;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.withSettings;
import static org.mockito.Mockito.when;

/**
 * 카탈로그 SQL 의 응답을 행 목록으로 흉내 내는 테스트 도구. 보낸 SQL 과 바인드 값을 남겨 방언 필터를 단언하게 한다.
 */
final class FakeCatalogRows {

    // 방언마다 읽는 칸이 달라 안 쓰이는 응답이 생긴다 — MockitoExtension 의 엄격 검사에서 뺀다.
    private static final MockSettings LENIENT = withSettings().strictness(Strictness.LENIENT);

    /** prepareStatement 한 번의 기록. */
    record Prepared(String sql, Map<Integer, String> params) {
    }

    final List<Prepared> prepared = new ArrayList<>();

    /** {@code mainSql} 에 맞는 SQL 만 {@code rows} 를 받고, 나머지(코멘트 조회 등)는 빈 응답을 받는다. */
    Connection connection(Predicate<String> mainSql, List<Map<String, Object>> rows) throws Exception {
        Connection connection = mock(Connection.class, LENIENT);
        when(connection.prepareStatement(anyString())).thenAnswer(inv -> {
            String sql = inv.getArgument(0);
            Map<Integer, String> params = new HashMap<>();
            prepared.add(new Prepared(sql, params));
            PreparedStatement ps = mock(PreparedStatement.class, LENIENT);
            doAnswer(set -> {
                params.put(set.getArgument(0), set.getArgument(1));
                return null;
            }).when(ps).setString(anyInt(), any());
            ResultSet rs = result(mainSql.test(sql) ? rows : List.of());
            when(ps.executeQuery()).thenReturn(rs);
            return ps;
        });
        return connection;
    }

    private static ResultSet result(List<Map<String, Object>> rows) throws Exception {
        ResultSet rs = mock(ResultSet.class, LENIENT);
        AtomicInteger cursor = new AtomicInteger(-1);
        AtomicInteger lastWasNull = new AtomicInteger(0);
        when(rs.next()).thenAnswer(inv -> cursor.incrementAndGet() < rows.size());
        when(rs.getString(anyString())).thenAnswer(inv -> {
            Object v = rows.get(cursor.get()).get(inv.<String>getArgument(0));
            lastWasNull.set(v == null ? 1 : 0);
            return v == null ? null : v.toString();
        });
        when(rs.getInt(anyString())).thenAnswer(inv -> {
            Object v = rows.get(cursor.get()).get(inv.<String>getArgument(0));
            lastWasNull.set(v == null ? 1 : 0);
            return v == null ? 0 : ((Number) v).intValue();
        });
        when(rs.getObject(anyString())).thenAnswer(inv -> rows.get(cursor.get()).get(inv.<String>getArgument(0)));
        when(rs.wasNull()).thenAnswer(inv -> lastWasNull.get() == 1);
        return rs;
    }

    /** {@code 이름, 값, 이름, 값 ...} 순으로 받아 한 행을 만든다. */
    static Map<String, Object> row(Object... pairs) {
        Map<String, Object> row = new HashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            row.put((String) pairs[i], pairs[i + 1]);
        }
        return row;
    }
}
