package com.daquv.quvi.agent.tool.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * EditTraining 의 인자 — op 마다 받는 칸은 {@code EditTrainingHandler} 가 정하고, 그 op 의 인자 record 로 다시 읽힌다.
 *
 * @param confirm 확인 카드의 [적용] 만 실행으로 읽는다
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record EditTrainingArgs(String op, String node, String from, List<String> workflowIds, Integer limit,
                               Integer perChoice, List<Long> ids, EditTrainingExamplesArgs.Filter filter,
                               Integer expectedCount, String status, String memo, String turn,
                               List<PickTrainingExampleAnswersArgs.Item> items, Long runId, String method,
                               Long headId, Double threshold, Boolean confirm) {
}
