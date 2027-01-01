package com.daquv.quvi.dto.dbbrowse;

import java.util.List;
import java.util.Map;

/**
 * 테이블 전체 데이터 내려받기 요청.
 *
 * <p>필터·정렬을 {@link TablePreviewRequest} 와 <b>같은 shape</b> 로 받는다 — 화면이 미리보기 요청에
 * format 만 얹어 보내면 되고, 그래서 "화면에 보이는 조건 그대로" 파일로 나간다는 것이 구조로 보장된다.
 *
 * @param format {@code "csv"} 또는 {@code "xlsx"}({@code "excel"} 별칭 허용). 비면 csv.
 * @param headerNames 컬럼명 → 파일 헤더에 쓸 이름. 화면이 헤더를 라벨로 보이고 있을 때만 온다(null 허용) —
 *        없는 컬럼·빈 값은 컬럼명 그대로 둔다. 필터·정렬·Masking 은 계속 컬럼명으로 판정한다.
 */
public record TableExportRequest(
        Long universeSourceId,
        String table,
        String schema,
        String format,
        TablePreviewRequest.SortSpec sort,
        List<TablePreviewRequest.ColumnFilter> filters,
        Map<String, String> headerNames) {
}
