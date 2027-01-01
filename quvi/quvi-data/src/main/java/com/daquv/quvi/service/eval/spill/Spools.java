package com.daquv.quvi.service.eval.spill;

import com.daquv.quvi.dto.query.SqlResult;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 비교 단계가 새 행 목록을 만들 때 쓰는 자리 — 입력 행이 채점 범위({@link SpillScope})에 있으면 같은 범위에
 * 만들어 예산을 넘으면 디스크로 가게 하고, 범위가 없으면 지금처럼 힙 목록을 준다.
 *
 * <p>함정: 비교 단계에서 행 수에 비례하는 목록을 {@code new ArrayList<>()} 로 만들면 그 단계만 결과를 힙에 통째로
 * 올린다. 범위는 입력 행을 따라 흐르므로 여기서 만든 목록만이 그 예산 안에 든다.
 */
public final class Spools {

    private Spools() {
    }

    /** 첫 번째로 범위에 든 목록의 범위. 없으면 null. */
    public static SpillScope scopeOf(List<?>... lists) {
        for (List<?> list : lists) {
            if (list instanceof Spool<?> s) {
                return s.scope();
            }
        }
        return null;
    }

    public static List<Object[]> newRows(SpillScope scope) {
        return scope == null ? new ArrayList<>() : Spool.inMemory(scope, SpoolCodec.ROWS);
    }

    public static List<Object> newValues(SpillScope scope) {
        return scope == null ? new ArrayList<>() : Spool.inMemory(scope, SpoolCodec.VALUES);
    }

    /** 안정 정렬한 새 목록 — 입력은 그대로다. */
    public static List<Object[]> sortRows(List<Object[]> rows, Comparator<? super Object[]> order,
                                          SpillScope scope) {
        return ExternalSort.sort(rows, order, SpoolCodec.ROWS, scope);
    }

    /** 안정 정렬한 새 목록 — 입력은 그대로다. */
    public static List<Object> sortValues(List<Object> values, Comparator<? super Object> order, SpillScope scope) {
        return ExternalSort.sort(values, order, SpoolCodec.VALUES, scope);
    }

    /** 더 쓰지 않을 목록의 예산·파일을 돌려준다. 힙 목록이면 아무것도 하지 않는다. */
    public static void discard(List<?> list) {
        if (list instanceof Spool<?> s) {
            s.discard();
        }
    }

    /**
     * 범위 밖 힙 행을 범위 안 목록으로 감싼다(복사하지 않는다) — 한쪽만 범위에 든 비교에서 다른 쪽에서 파생되는
     * 목록도 같은 예산을 따르게 한다.
     */
    public static SqlResult adopt(SqlResult result, SpillScope scope) {
        if (result == null || scope == null || result.rows() instanceof Spool<?>) {
            return result;
        }
        return new SqlResult(result.columns(), Spool.adopt(scope, SpoolCodec.ROWS, result.rows()));
    }
}
