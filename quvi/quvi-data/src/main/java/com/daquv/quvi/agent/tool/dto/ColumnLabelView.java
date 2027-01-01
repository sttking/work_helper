package com.daquv.quvi.agent.tool.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 결과 열 하나가 어떤 이름으로 보이는지와 그 이름이 어디서 오는지. Semantic Layer label 이 있으면 저장소보다
 * 먼저 쓰인다. {@code shown} 이 비면 다음 답에서 agent 가 새로 짓거나, table 마다 달라 하나로 말할 수 없다
 * ({@code shownFrom} 이 어느 쪽인지 적는다).
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ColumnLabelView(
        String column,
        String shown,
        String shownFrom,
        List<SemanticLabel> semanticLayer,
        List<ColumnLabelRow> store) {

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record SemanticLabel(String column, String label) {}
}
