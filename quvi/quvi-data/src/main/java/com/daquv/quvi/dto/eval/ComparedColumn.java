package com.daquv.quvi.dto.eval;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * 결과 비교가 실제로 견준 gold 열 하나와, 값으로 짝지어진 pred 열 — 결과표에서 어느 열이 비교에 쓰였는지를
 * 가리는 데만 쓴다. 이름만 담는다: {@link SqlEvalResult.ColumnMatch} 의 값 예시는 고객 데이터라 영속하지 않는다.
 *
 * @param pred 짝을 못 찾았으면 null
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ComparedColumn(String gold, String pred) {

    /** 열 대조까지 가지 못한 비교(행 수 불일치 등)는 null. */
    public static List<ComparedColumn> of(SqlEvalResult ev) {
        if (ev == null || ev.getColumnMatches() == null || ev.getColumnMatches().isEmpty()) return null;
        return ev.getColumnMatches().stream()
                .map(m -> new ComparedColumn(m.getGoldColumn(), m.getPredColumn()))
                .toList();
    }
}
