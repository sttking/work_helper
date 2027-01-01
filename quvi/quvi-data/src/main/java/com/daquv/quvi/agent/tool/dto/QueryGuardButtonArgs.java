package com.daquv.quvi.agent.tool.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * EditResources area queryGuard 버튼의 values — op 마다 쓰는 칸만 읽는다. 행 하나를 가리키는 op 의 SQL id 는 EditResources 의 id 다.
 *
 * @param runId 카드를 세울 때 버튼이 지은 취소 토큰 — trialRun·loadBench 의 카드에 실리고, op cancel 이 그 값을 받는다
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record QueryGuardButtonArgs(Long dbConnectionId, List<Long> sqlIds, List<String> sqls, String sql, String note,
                                   String runId) {
}
