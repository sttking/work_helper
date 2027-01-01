package com.daquv.quvi.dto.eval;

import java.util.List;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Run detail 의 결과 페이지. 클라이언트가 after=<lastResultId> 로 다음 페이지를 요청한다.
 * 한 페이지의 byte 수가 WebClient buffer 임계 (default 10MB) 보다 충분히 작도록 size 를 정한다.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class EvalRunResultsPageDto {
    private List<EvalRunResultDto> results;
    private Long lastResultId;
    private boolean hasMore;
    private long total;
}
