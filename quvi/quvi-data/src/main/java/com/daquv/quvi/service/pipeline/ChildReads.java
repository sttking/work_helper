package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition.Child;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.UnpivotItem;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * unpivot·explode 자식의 칸이 읽는 field 를 부모 레코드의 경로로 되돌린다 — 자식은 부모 레코드를 읽으므로 칸을 감추는 선택
 * (싣지 않음·암호화)과 모양 보고가 같은 레코드의 경로로 견줘야 한다. 배열 자식은 자기 원소를 읽어 되돌릴 것이 없다.
 */
final class ChildReads {

    private ChildReads() {
    }

    /** 자식의 칸이 읽는 {@code path} 가 부모 레코드의 어느 경로들인가 — {@code _value} 는 칸 하나하나의 경로다. */
    static List<String> expand(Child c, String path) {
        if (path == null) return List.of();
        if (c == null || !c.fansOut()) return List.of(path);
        if (isSynthetic(path, RecordTransformer.VALUE)) return c.unpivotOrEmpty().stream().map(UnpivotItem::path).toList();
        if (isSynthetic(path, RecordTransformer.PIECE)) return c.explode() == null ? List.of() : List.of(c.explode().path());
        if (isSynthetic(path, RecordTransformer.NAME) || isSynthetic(path, RecordTransformer.INDEX)) return List.of();
        return List.of(path);
    }

    /** 자식이 정의로 읽는 부모 레코드의 경로 — 칸 목록·글, 칸의 경로, 식과 행 조건이 읽는 것. */
    static Set<String> reads(Child c, boolean dbRows) {
        Set<String> out = new LinkedHashSet<>();
        if (!c.fansOut()) return out;
        for (UnpivotItem i : c.unpivotOrEmpty()) addPath(out, i.path());
        if (c.explode() != null) addPath(out, c.explode().path());
        for (Column col : c.columnsOrEmpty()) {
            if (col.computed()) {
                for (String p : parse(col.expression(), dbRows)) out.addAll(expand(c, p));
            } else {
                out.addAll(expand(c, col.pathOrName()));
            }
        }
        if (c.hasRowFilter()) for (String p : parse(c.rowFilter(), dbRows)) out.addAll(expand(c, p));
        return out;
    }

    /** 칸 식·행 조건이 읽는 경로(부모 레코드의 경로로 되돌린 것) — 읽을 수 없는 식은 저장 검사가 거르니 여기선 건너뛴다. */
    static List<String> expressionPaths(Child c, String expression, boolean dbRows) {
        List<String> out = new ArrayList<>();
        for (String p : parse(expression, dbRows)) out.addAll(expand(c, p));
        return out;
    }

    static String lower(String path) {
        return path.toLowerCase(Locale.ROOT);
    }

    private static boolean isSynthetic(String path, String name) {
        return path.equals(name) || path.startsWith(name + ".");
    }

    private static void addPath(Set<String> out, String path) {
        if (path != null && !path.isBlank()) out.add(path);
    }

    private static Set<String> parse(String expression, boolean dbRows) {
        try {
            return RecordExpression.parse(expression, dbRows).paths();
        } catch (RecordExpression.Invalid e) {
            return Set.of();
        }
    }
}
