package com.daquv.quvi.dto.eval;

import java.util.List;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** run 목록의 한 page. {@code triggeredByOptions} 는 filter 와 무관하게 그 Universe 의 실행자 전부다. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class EvalRunPageDto {
    private List<EvalRunSummaryDto> content;
    private int page;
    private int size;
    private long totalElements;
    private int totalPages;
    private List<String> triggeredByOptions;
    private String sort;
}
