package com.daquv.quvi.dto.eval;

import org.springframework.util.MultiValueMap;

import java.util.List;
import java.util.Map;

/**
 * Eval Case 목록을 거르는 조건 — 검색어·번호와 좁히기(분류 축·묶음·이 Branch 가 바꾼 묶음·Semantic Column·고른 run). 낱값만 싣는다:
 * 어느 Eval Case 가 드는지는 {@code EvalCaseSearchService} 가 푼다. {@code numbers} 는 화면에 보이는 번호(display_no)다.
 * {@code axis} 가 null 이면 분류로 좁히지 않는다.
 */
public record EvalCaseSearch(String q, String searchIn, String numbers, ClassifyAxis axis, List<String> groups,
        boolean changed, String table, String column, Long run) {

    private static final Map<String, ClassifyAxis> AXIS_OF = Map.of(
            "tables", ClassifyAxis.HETEROGENEOUS, "duplicates", ClassifyAxis.HOMOGENEOUS,
            "coverage", ClassifyAxis.FEATURE_COVERAGE, "turns", ClassifyAxis.MULTITURN, "levels", ClassifyAxis.PASS_LEVEL);

    /**
     * 화면 주소와 같은 이름(q·searchIn·evalCaseIds·by·group·changed·table·column·run)으로 읽는다. 묶음 키는 `,` 를 품는다(Models 는
     * 테이블 이름을 `,` 로 이은 것) — 낱값 파라미터로 받으면 Spring 이 `,` 에서 쪼개므로 원본 값 목록에서 읽는다.
     */
    public static EvalCaseSearch of(MultiValueMap<String, String> params) {
        String by = params.getFirst("by");
        boolean none = "none".equals(by);
        // Map.of 는 null 키 조회에 NPE 를 던진다 — by 를 안 준 요청이 대부분이다.
        ClassifyAxis axis = none ? null : AXIS_OF.getOrDefault(by == null ? "tables" : by, ClassifyAxis.HETEROGENEOUS);
        List<String> groups = none ? List.of()
                : params.getOrDefault("group", List.of()).stream().filter(g -> g != null && !g.isBlank()).toList();
        boolean changed = !none && "1".equals(params.getFirst("changed"));
        String table = params.getFirst("table");
        String column = params.getFirst("column");
        boolean element = table != null && !table.isBlank() && column != null && !column.isBlank();
        String run = params.getFirst("run");
        return new EvalCaseSearch(params.getFirst("q"), params.getFirst("searchIn"), params.getFirst("evalCaseIds"),
                axis, groups, changed, element ? table : "", element ? column : "",
                run != null && run.matches("[1-9]\\d{0,17}") ? Long.valueOf(run) : null);
    }

    public boolean hasColumn() {
        return !table.isEmpty() && !column.isEmpty();
    }

    public boolean hasRun() {
        return run != null;
    }

    public boolean narrows() {
        return !groups.isEmpty() || changed || hasColumn() || hasRun();
    }
}
