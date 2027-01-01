package com.daquv.quvi.agent.tool.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * 계약: {@code action} 은 문자열로 받는다 — 값이 틀렸을 때 역직렬화가 터지면 agent 가 무엇이 틀렸는지 못 받는다.
 *
 * @param shownIds 열 하나의 저장소 쓰기 카드만 싣는다 — 카드가 보인 바뀌는 행: 내리기는 거절될 ACTIVE 행, 지정은 문구가 고쳐
 *                 쓰일 운영자 행(새 행을 더하면 빈 목록). [적용] 은 이 행만 바꾼다. agent 가 준 값은 읽지 않는다
 * @param displayType 지정이 저장소에 새 행을 더할 때 그 행의 Display Type. 저장소 행이 하나도 없는 열이면 있어야 한다
 * @param labels Semantic Layer column 여럿의 label 을 Branch 에 한 번에 쓴다. column·label·remove·ids 와 함께 받지 않는다
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record EditColumnLabelArgs(
        String column,
        String label,
        Boolean remove,
        List<Long> ids,
        String action,
        Boolean confirm,
        List<Long> shownIds,
        List<LabelEntry> labels,
        String displayType) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record LabelEntry(String column, String label) {}
}
