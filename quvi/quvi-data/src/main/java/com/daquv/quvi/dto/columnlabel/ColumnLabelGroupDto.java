package com.daquv.quvi.dto.columnlabel;

import java.util.List;

/**
 * 같은 라벨 문구가 붙은 행들 — 묶음 안의 Column 이 여럿이다.
 *
 * @param rows 그 문구의 모든 행 — 고른 상태와 검색어로 거르지 않는다
 */
public record ColumnLabelGroupDto(String key, List<ColumnLabelDto> rows) {
}
