package com.daquv.quvi.dto.codemapping;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * 값 화면의 한 페이지. {@code total} 은 거르기에 걸린 행 수(가려진 수집 값 포함)이고, {@code liveCount}·{@code manualCount}
 * 는 거르기와 무관한 mapping 전체의 수다 — 머리 줄의 건수는 거르기로 바뀌지 않는다.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CodeValuePageDto {

    private List<CodeValueDto> items;
    private long total;
    private int page;
    private int size;
    private long liveCount;
    private long manualCount;
    /** 실제로 건 정렬 {@code 열,방향}. */
    private String sort;
}
