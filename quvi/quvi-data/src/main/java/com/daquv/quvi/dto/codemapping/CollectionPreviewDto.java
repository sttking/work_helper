package com.daquv.quvi.dto.codemapping;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CollectionPreviewDto {
    /** 수집이 담을 행 수 — 이름·코드 값이 둘 다 있는 행만 센다. */
    private int rowCount;
    /** 앞쪽 몇 행. 한 행은 {@code [name, code_value]}. */
    private List<String[]> rows;
    /** 결과에 없는 열({@code name}·{@code code_value}). 비어 있지 않으면 수집이 실패한다. */
    private List<String> missingColumns;
    private long elapsedMs;
}
