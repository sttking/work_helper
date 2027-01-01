package com.daquv.quvi.service.eval.spill;

import com.daquv.quvi.dto.query.SqlResult;

import java.util.AbstractList;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * 채점이 끝난 결과 표에서 남기는 행 — 앞 {@code head} 행과 끝 {@code tail} 행. {@link #size} 는 전체 행 수다.
 *
 * <p>함정: 가운데 행은 없다 — {@link #get} 이 던진다. 결과를 남긴 뒤의 소비자(결과표 저장·미리보기)는 앞부분과
 * 끝부분만 읽는다. 전 행이 필요한 계산은 채점 범위를 닫기 전에 한다.
 */
public final class RetainedRows extends AbstractList<Object[]> {

    private final List<Object[]> head;
    private final List<Object[]> tail;
    private final int total;

    private RetainedRows(List<Object[]> head, List<Object[]> tail, int total) {
        this.head = head;
        this.tail = tail;
        this.total = total;
    }

    /** 범위가 닫혀도 읽히는 사본. 행이 {@code headRows + tailRows} 이하면 전부 남긴다. 이미 남긴 결과는 그대로 둔다. */
    public static SqlResult retain(SqlResult result, int headRows, int tailRows) {
        if (result == null) {
            return null;
        }
        List<Object[]> rows = result.rows();
        if (rows instanceof RetainedRows) {
            return result;
        }
        int total = rows.size();
        if (total <= headRows + tailRows) {
            List<Object[]> all = new ArrayList<>(total);
            try (Cursor<Object[]> c = Cursor.of(rows)) {
                while (c.hasNext()) all.add(c.next());
            }
            return new SqlResult(result.columns(), all);
        }
        List<Object[]> head = new ArrayList<>(headRows);
        Deque<Object[]> tail = new ArrayDeque<>(tailRows);
        try (Cursor<Object[]> c = Cursor.of(rows)) {
            while (c.hasNext()) {
                Object[] row = c.next();
                if (head.size() < headRows) {
                    head.add(row);
                    continue;
                }
                if (tailRows == 0) break;
                if (tail.size() == tailRows) tail.removeFirst();
                tail.addLast(row);
            }
        }
        return new SqlResult(result.columns(), new RetainedRows(head, new ArrayList<>(tail), total));
    }

    @Override
    public Object[] get(int index) {
        if (index < 0 || index >= total) {
            throw new IndexOutOfBoundsException("index " + index + ", size " + total);
        }
        if (index < head.size()) {
            return head.get(index);
        }
        int fromTail = index - (total - tail.size());
        if (fromTail >= 0) {
            return tail.get(fromTail);
        }
        throw new IllegalStateException("채점 뒤에 남기지 않은 가운데 행이다 (" + index + "/" + total + ")");
    }

    @Override
    public int size() {
        return total;
    }
}
