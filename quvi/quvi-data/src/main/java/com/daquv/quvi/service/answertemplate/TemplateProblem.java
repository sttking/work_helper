package com.daquv.quvi.service.answertemplate;

/**
 * 못 채운 구멍 하나 — 린터의 지적 한 건처럼 어느 구멍의 어느 식이 어떤 규칙을 어겼는지와 고치는 법을 담는다.
 *
 * @param hole       문장 안에서 1부터 센 구멍 번호. 구멍 밖의 문법 오류(닫히지 않은 중괄호 등)는 0
 * @param expression 그 구멍의 식. 구멍 밖의 오류는 null
 * @param fix        이 규칙을 지키는 방법
 * @param example    이 구멍의 식과 실제 컬럼 이름으로 쓴 고친 예. 만들 수 없으면 null
 * @param cause      던져졌던 예외 — wire 에는 실리지 않는다
 */
public record TemplateProblem(int hole, String expression, TemplateRule rule, String message, String fix,
                              String example, TemplateEvalException cause) {
}
