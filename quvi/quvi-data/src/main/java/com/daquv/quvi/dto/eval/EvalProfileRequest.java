package com.daquv.quvi.dto.eval;

import java.util.Map;

/** @param attributes Request Attribute 이름({@code {{}}} 없이) → 값(문자열) 또는 값 목록 */
public record EvalProfileRequest(Long universeId, String name, Map<String, Object> attributes) {
}
