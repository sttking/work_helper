package com.daquv.quvi.agent.tool.dto;

import java.util.List;
import java.util.Map;

/**
 * 읽기 전용이 아닌 문장을 사람에게 묻는 ExecuteSql 의 응답 — 확인 카드의 한 모양에서 {@code impact} 자리에 Query Breakdown 이
 * 선다. 아무것도 돌지 않았고, 사람의 승인만 그 사람으로 돈다.
 *
 * @param card  승인이 다시 실행할 호출 — 그 호출의 인자 그대로다
 */
public record WriteAskData(String message, boolean applied, boolean confirmRequired, List<String> targets,
                           Map<String, Object> writeBreakdown, ConfirmCard card) {
}
