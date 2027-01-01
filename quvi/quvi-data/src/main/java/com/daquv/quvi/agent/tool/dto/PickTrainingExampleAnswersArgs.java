package com.daquv.quvi.agent.tool.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * @param turn    후보를 한 prompt 로 판정하는 node 에서만 — 답할 turn(예제의 sourceWorkflowId). 그 node 의 {@code items} 는 이 turn 의
 *                후보에 대한 제안일 뿐이다
 * @param op      카드가 다시 부를 EditTraining 의 op(pickAnswers) — 카드는 이 record 를 그대로 싣는다
 * @param confirm 확인 카드의 [적용] 만 실행으로 읽는다 — agent 가 넘긴 값은 미리보기에서 멈춘다
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record PickTrainingExampleAnswersArgs(String op, String node, String turn, List<Item> items, Boolean confirm) {

    /** @param answer 선택지의 뜻, 또는 none(고른 답을 지운다). 카드에서 사람이 고친 값이 들어온다 */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Item(Long id, String answer) {
    }
}
