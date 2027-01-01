package com.daquv.quvi.dto.decision;

/**
 * Training Run 이 Training Example 을 그릴 때 그 질문 앞에 붙이는 앞 교환 하나.
 *
 * @param question 그 교환에서 판정한 질문. 교환에서 질문을 읽지 못하면 null
 * @param answer   그때 Decision Head 가 고른 선택지의 뜻. 사람이 고른 답이 아니다. 예제에 답을 고르기 전에는 가려 null
 * @param workflowId 그 질문을 판정한 turn. 모르면 null
 */
public record DecisionEarlierExchangeDto(String question, String answer, String workflowId) {
}
