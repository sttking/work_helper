package com.daquv.quvi.dto.dbbrowse;

import java.util.List;

/**
 * 테이블 미리보기 요청.
 *
 * <p>{@code universeSourceId} 가 null 이면 서버가 기본 좌표를 고른다 — 지목은 호출자의 Universe 가
 * 묶은 것이어야 한다.
 *
 * <p>GET 쿼리스트링이 아니라 본문으로 받는다 — 필터가 "컬럼 N개 × 값 M개" 구조라 값에 구분자·개행이
 * 섞이면 쿼리스트링 인코딩이 취약해지고, 값 목록이 길면 URL 길이 상한에 걸린다.
 */
public record TablePreviewRequest(
        Long universeSourceId,
        String table,
        String schema,
        Integer limit,
        Integer offset,
        SortSpec sort,
        List<ColumnFilter> filters) {

    /** @param direction {@code "desc"} 만 내림차순, 그 외(null 포함)는 오름차순으로 읽는다. */
    public record SortSpec(String column, String direction) {
    }

    /**
     * @param values      선택된 값. 컬럼값을 문자열로 CAST 해 비교한다 — distinct 목록
     *                    ({@link ColumnStatsDto})을 만드는 방식과 같아야 화면에서 고른 값이 그대로 걸린다.
     * @param includeNull NULL 행 포함 여부. NULL 은 {@code IN} 으로 못 걸러 따로 받는다.
     */
    public record ColumnFilter(String column, List<String> values, boolean includeNull) {
    }
}
