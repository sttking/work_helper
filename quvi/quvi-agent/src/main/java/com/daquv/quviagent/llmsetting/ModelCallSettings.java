package com.daquv.quviagent.llmsetting;

/**
 * 등록한 모델 하나의 호출 칸. 비면(null) 그 칸은 제품 기본값을 따르고, 모델 계열이 받지 않는 값은 요청을 만들 때 계열 규칙이 싣지 않는다.
 *
 * @param verbosity 비면 null — 아니면 low·medium·high
 * @param effort    비면 null — 아니면 none·low·medium·high. 대화가 정한 effort 가 이긴다
 */
public record ModelCallSettings(Double temperature, Double topP, Integer topK, Integer thinkingBudget,
                                String verbosity, String effort, Boolean streaming) {

    public static final ModelCallSettings NONE = new ModelCallSettings(null, null, null, null, null, null, null);
}
