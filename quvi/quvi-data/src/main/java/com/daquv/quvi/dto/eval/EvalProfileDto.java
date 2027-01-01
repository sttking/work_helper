package com.daquv.quvi.dto.eval;

import java.util.Map;

/**
 * Eval Profile 한 벌. 값은 Profile 이름으로만 밖에 나간다 — 실행 결과·run 조건·내보내기에는 이 객체가 아니라
 * 이름이 실린다.
 *
 * @param attributes Request Attribute 이름 → 값(문자열) 또는 값 목록. 빈 목록은 "해당 값이 없다" 이다
 */
public record EvalProfileDto(String name, Map<String, Object> attributes) {
}
