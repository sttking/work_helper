package com.daquv.quvi.agent.tool.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * EditUniverses 의 인자 — op 마다 받는 칸은 {@code EditUniversesHandler} 가 잰다.
 *
 * @param name    op dissolve 에서는 카드를 누른 사람이 다시 친 이름이다 — agent 가 준 값은 카드에 싣지 않는다
 * @param entryId op assignmentCondition 이 condition 대신 — 그 Resources Version 이 남긴 조건으로 되돌린다
 * @param confirm 확인 카드의 [적용] 만 실행으로 읽는다
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record EditUniversesArgs(String op, Long universeId, String name, List<Long> dbSourceIds, String userId,
                                String condition, String entryId, Boolean confirm) {
}
