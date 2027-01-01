package com.daquv.quvi.dto.mcpevent;

import java.util.List;
import java.util.Map;

/**
 * @param universeSourceId 조건 SQL 이 도는 DB Source 자리. 비면 Universe 가 든 DB Source 가 하나일 때만 그것, 아니면 비워 둔다
 * @param memo             요청에 붙이는 한 줄 — 승인하는 사람이 읽는다
 * @param arguments        [조건 시험] 이 쓰는 인자 — 저장에는 쓰지 않는다
 */
public record McpEventConditionRequest(String name, String description, String sql,
                                       List<McpEventCondition.Parameter> parameters, Integer everyMinutes, String cron,
                                       String notifyOn, String keyColumn, String payload, boolean enabled,
                                       Long universeSourceId, String memo, Map<String, Object> arguments) {
}
